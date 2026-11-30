# ZRemote — pilotage Wi-Fi des hybrides Nikon Z (cible : Z6 III)

Application Android de contrôle à distance par PTP/IP. **État : phase 0 (recherche)**. Le protocole est implémenté et testé contre un simulateur ; il reste à le valider sur un vrai boîtier.

> Projet indépendant, non affilié à Nikon. « Nikon » et « Z6 III » ne servent qu'à indiquer la compatibilité.

## Modules

| Module | Rôle | Plateforme |
|---|---|---|
| `core:ptp` | Codec PTP (ISO 15740) : types, datasets DeviceInfo/DevicePropDesc, codes standard et Nikon | JVM pur |
| `core:ptpip` | Transport PTP/IP (CIPA DC-005) : paquets, client deux canaux, trace | JVM + coroutines |
| `core:camera` | Façade `NikonCamera` : session, propriétés, déclenchement, visée, événements | JVM |
| `tools:simulator` | Appareil PTP/IP simulé (tests, développement sans boîtier, appairage simulé) | JVM |
| `tools:bench` | `zbench`, banc d'exploration en ligne de commande (inventaire, trace hexadécimale) | JVM |
| `app` | Application Android « sonde » : Wi-Fi de l'appareil, connexion, inventaire, déclenchement, visée | Android (minSdk 29) |

Les modules `core:*` sont du Kotlin/JVM sans dépendance Android : ils sont réutilisés tels quels par l'app et testés sans émulateur.

## Construire et tester

Prérequis : JDK 17+ (testé avec 21). Pour `:app`, un SDK Android avec la plateforme `android-37.2` (`ANDROID_HOME` ou `local.properties`). Sans SDK, `:app` est simplement ignoré.

```bash
./gradlew build                      # compilation, tests, lint
./gradlew :core:camera:test          # tests d'intégration client ↔ simulateur
./gradlew :app:assembleDebug         # APK : app/build/outputs/apk/debug/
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
```

Le GUID de l'initiateur est conservé dans `.zremote-guid` (l'appairage Nikon pourrait en dépendre) ; on peut l'imposer avec `--guid`.

Protocole et procédure de la phase 0 : [`docs/phase0/`](docs/phase0/README.md).
