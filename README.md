# IPTV Player (Android)

Lecteur IPTV Android (Kotlin / Jetpack Compose / Media3 ExoPlayer).
Sources Xtream Codes, multi-playlists, choix de qualité, EPG, fiches films,
reprise de lecture, gestes, catégories configurables, lecture auto.

## Compilation automatique (GitHub Actions)

À chaque « commit » sur la branche `main`, GitHub construit l'APK tout seul.

Pour récupérer l'APK :
- **Lien direct** (le plus simple, à ouvrir sur le téléphone) :
  `https://github.com/<ton-compte>/<ton-repo>/releases/latest/download/app-debug.apk`
- ou onglet **Actions** du dépôt → dernier build → section **Artifacts** → `app-debug`.

## Modifier l'appli ensuite

Éditer `app/src/main/java/com/iptv/player/MainActivity.kt` directement dans
l'éditeur web de GitHub, valider (« Commit »), attendre ~3-4 min que le build
finisse, puis retélécharger l'APK via le lien ci-dessus.
