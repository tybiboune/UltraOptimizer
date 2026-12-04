# Installer ZRemote sur le téléphone (APK, sans Play Store)

## Première installation

1. Copier `zremote-<version>-<code>.apk` sur le téléphone (téléchargement, câble USB, partage).
2. L'ouvrir depuis l'application Fichiers. Android demande d'**autoriser l'installation d'applications inconnues** pour l'application qui ouvre le fichier (Fichiers, Chrome…) : accepter pour cette application uniquement.
3. Installer, puis ouvrir ZRemote. Google Play Protect peut afficher « application non reconnue » : choisir *Installer quand même* (l'application n'est simplement pas publiée sur le Play Store).

Android 10 ou plus récent requis.

## Premier essai sans boîtier

Écran de connexion › **Essayer sans boîtier (démo)** : un Z6 III simulé tourne dans l'application (visée animée, réglages, déclenchement, galerie, timelapse, studio…). Rien ne sort du téléphone.

## Avec le Z6 III

Boîtier : Réseau › Connecter à l'ordinateur › connexion directe (point d'accès). Saisir dans ZRemote le SSID et le mot de passe affichés, puis l'adresse IP (192.168.1.1 en général). Les points à valider sur un vrai boîtier sont listés dans `docs/phase0` à `docs/phase4`.

## Mises à jour

- **Dans l'application** : Outils › Diagnostic › *Rechercher une mise à jour* consulte les Releases GitHub du dépôt et propose de télécharger la nouvelle APK, qui s'installe **par-dessus** l'ancienne, réglages conservés.
- Condition : chaque version doit être signée avec **la même clé**. Une APK signée avec une autre clé est refusée par Android (il faudrait désinstaller, ce qui efface réglages et presets).

## Clé de signature

La clé (`zremote-release.jks`) et ses mots de passe sont fournis à part : **à conserver précieusement et à ne jamais publier** (le dépôt est public). Sa perte empêche les mises à jour par-dessus.

Pour que GitHub produise les APK suivantes, ajouter dans *Settings › Secrets and variables › Actions* du dépôt :

| Secret | Valeur |
|---|---|
| `ZREMOTE_KEYSTORE_BASE64` | `base64 -w0 zremote-release.jks` |
| `ZREMOTE_KEYSTORE_PASSWORD` | mot de passe du magasin |
| `ZREMOTE_KEY_ALIAS` | `zremote` |
| `ZREMOTE_KEY_PASSWORD` | mot de passe de la clé |

Publier une version : augmenter `versionCode` et `versionName` dans `app/build.gradle.kts`, compléter `docs/install/CHANGELOG.md`, puis pousser une étiquette `z6remote-v<version>` (ex. `z6remote-v0.5.1`). Le workflow **z6remote-apk** teste, signe, vérifie et publie la Release avec l'APK.

En local : `ZREMOTE_KEYSTORE=… ZREMOTE_KEYSTORE_PASSWORD=… ZREMOTE_KEY_ALIAS=zremote ZREMOTE_KEY_PASSWORD=… ./gradlew :app:assembleRelease` → `app/build/outputs/apk/release/app-release.apk`.
