# Lofi Music

App de música para Android con el look de **lofi de terminal**: YouTube Music y la música del teléfono en un solo
reproductor, con estilos XMB y ctOS.

- `:app` — la app (Jetpack Compose). Estilos XMB y ctOS; presets en `.lofitema`
  ([app/src/main/assets/temas](app/src/main/assets/temas/README.md): agrega el tuyo con un PR).
- `:youtube` — motor InnerTube tomado de [ArchiveTune](https://github.com/rukamori/ArchiveTune) `core`, sin GenreBlock.
- `:deobfuscator` — firma/`n` de YouTube con QuickJS (youtubei.js), de [rukamori/morideobfuscator](https://github.com/rukamori/morideobfuscator).
- Audio de YouTube con tres motores en cadena: youtubei.js con tokens PO → NewPipeExtractor → visionOS.

```
./gradlew assembleDebug --no-daemon
```

Llaves en `local.properties` (no se sube): `sdk.dir`, `LASTFM_API_KEY`, `LASTFM_SECRET` y la firma de release
(`RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`). Sin las de Last.fm
la app funciona igual, solo sin scrobbles.

## APK

```
./gradlew assembleRelease --no-daemon
```

Sale en `app/build/outputs/apk/release/app-arm64-v8a-release.apk`, firmado con tu propia llave (ruta en
`RELEASE_STORE_FILE`). **Respáldala**: sin ella no se puede actualizar la app instalada.

Los APK firmados de cada versión están en [lofi-music-releases](https://github.com/kendoulises05-svg/lofi-music-releases).

## Créditos y licencias

Lofi Music es software libre bajo GPL-3.0 (ver [LICENSE](LICENSE)).

- `:youtube` — cliente InnerTube de ArchiveTune core (© Rukamori, GPL-3.0), modificado en 2025–2026:
  sin GenreBlock, cambios de motores de audio.
- `:deobfuscator` — de rukamori/morideobfuscator (GPL-3.0), modificado en 2025–2026.
- Partes de `app/` (`potoken/`, `playback/`, `auth/LoginScreen.kt`, `assets/po_token.html`…) vienen de ArchiveTune
  (GPL-3.0) y conservan su aviso de copyright; modificadas en 2025–2026.
- NewPipeExtractor (GPL-3.0) como dependencia de Gradle.
- youtubei.js (MIT, © LuanRT) y sus dependencias van empaquetados en el bundle de `:deobfuscator`; avisos en
  [licenses/youtubei.js-y-dependencias.txt](licenses/youtubei.js-y-dependencias.txt).
- Letras, todas SIL OFL 1.1 (en [licenses/](licenses)): JetBrains Mono, DM Sans, Rajdhani y Share Tech Mono.
