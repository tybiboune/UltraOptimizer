# ZRemote — pilotage Wi-Fi des hybrides Nikon Z (cible : Z6 III)

Application Android de contrôle à distance par PTP/IP. **État : version 0.5.0, distribuée en APK signée (sans Play Store), avec mode démo intégré.** Phases 1 à 4 livrées sur simulateur ; interface en anglais et en français, widget, tuile, diagnostic, mises à jour depuis l'application. Installation : [docs/install](docs/install/README.md). MVP (visée, mise au point par toucher, déclenchement, PASM, scènes, reconnexion automatique) ; outils avancés (histogramme, focus peaking, zébras, timelapse, bracketing, pose B, presets, galerie, transferts, séance écran éteint) ; outils pro (vidéo, fausses couleurs, LUT, empilement de mises au point, séquenceur, studio avec XMP et envoi FTP/SMB, plusieurs boîtiers, sauvegarde des réglages, tablette). La validation sur un vrai boîtier (phase 0) reste à faire.

> Projet indépendant, non affilié à Nikon. « Nikon » et « Z6 III » ne servent qu'à indiquer la compatibilité.

## Modules

| Module | Rôle | Plateforme |
|---|---|---|
| `core:ptp` | Codec PTP (ISO 15740) : types, datasets DeviceInfo/DevicePropDesc, codes standard et Nikon | JVM pur |
| `core:ptpip` | Transport PTP/IP (CIPA DC-005) : paquets, client deux canaux, trace | JVM + coroutines |
| `core:camera` | `NikonCamera` (opérations) et `CameraController` (session, reconnexion, réglages, visée, scènes), séquences, analyse d'image, séquenceur | JVM |
| `core:studio` | Séance studio (renommage, XMP, journal, rapprochement), envoi FTP/SMB | JVM |
| `tools:simulator` | Appareil PTP/IP simulé (tests, développement sans boîtier, appairage simulé) | JVM |
| `tools:bench` | `zbench`, banc d'exploration en ligne de commande (inventaire, trace hexadécimale) | JVM |
| `app` | Application Android (Compose) : connexion, écran de prise de vue, modes Simple et Avancé | Android (minSdk 29) |

Les modules `core:*` sont du Kotlin/JVM sans dépendance Android : ils sont réutilisés tels quels par l'app et testés sans émulateur.

## Construire et tester

Prérequis : JDK 17+ (testé avec 21). Pour `:app`, un SDK Android avec la plateforme `android-37.2` (`ANDROID_HOME` ou `local.properties`). Sans SDK, `:app` est simplement ignoré.

```bash
./gradlew build                      # compilation, tests, lint
./gradlew :core:camera:test          # tests d'intégration client ↔ simulateur
./gradlew :app:assembleDebug         # APK : app/build/outputs/apk/debug/
./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true   # captures d'écran : app/build/outputs/roborazzi/
```

Si Maven Central limite le débit (HTTP 429) : `export ZREMOTE_MAVEN_MIRROR=https://maven-central.storage-download.googleapis.com/maven2/`.

## Banc d'exploration `zbench`

```bash
./gradlew :tools:bench:installDist :tools:simulator:installDist
tools/simulator/build/install/simulator/bin/simulator 15740 127.0.0.1 &   # ou un vrai boîtier
B=tools/bench/build/install/zbench/bin/zbench
$B --host 127.0.0.1 info                      # opérations/événements/propriétés annoncés
$B --host 127.0.0.1 props inventaire.tsv      # inventaire complet des propriétés
$B --host 127.0.0.1 --trace trace.log capture # déclenchement + journal hexadécimal
$B --host 127.0.0.1 liveview 50 lv/           # cadence de visée, en-tête Nikon conservé
$B --host 127.0.0.1 op 0x90C8                 # opération brute (exploration)
$B --host 127.0.0.1 ls                        # fichiers des cartes
$B --host 127.0.0.1 fetch 0x10001 photo.jpg   # téléchargement par blocs, débit
$B --host 127.0.0.1 bulb 5                    # pose B de 5 s (vitesse sur Bulb, mode M)
$B --host 127.0.0.1 movie 5                   # vidéo de 5 s
$B --host 127.0.0.1 mf far 500                # mise au point motorisée
```

Le GUID de l'initiateur est conservé dans `.zremote-guid` (l'appairage Nikon pourrait en dépendre) ; on peut l'imposer avec `--guid`.

Documentation : [phase 0 — recherche](docs/phase0/README.md) · [phase 1 — MVP](docs/phase1/README.md) · [phase 2 — outils avancés](docs/phase2/README.md) · [phase 3 — outils pro](docs/phase3/README.md) · [phase 4 — finition](docs/phase4/README.md) · [phase 5 — distribution APK](docs/phase5/README.md) · [installation](docs/install/README.md) · [confidentialité](PRIVACY.md).

Traductions : modifier `tools/i18n/strings.py`, puis `python3 tools/i18n/generate.py`.
