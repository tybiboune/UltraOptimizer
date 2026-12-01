# Bêta fermée — mode opératoire

## 1. Clé de publication (une fois)

```bash
keytool -genkeypair -keystore zremote-upload.jks -alias zremote -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 zremote-upload.jks   # valeur du secret ZREMOTE_KEYSTORE_BASE64
```

Conserver la clé hors du dépôt (gestionnaire de mots de passe). Activer **Play App Signing** : Google détient la clé de signature finale, cette clé n'est que la clé d'importation (remplaçable).

## 2. Secrets GitHub (Settings › Secrets and variables › Actions)

| Secret | Contenu |
|---|---|
| `ZREMOTE_KEYSTORE_BASE64` | Fichier .jks encodé en base64 |
| `ZREMOTE_KEYSTORE_PASSWORD` | Mot de passe du magasin |
| `ZREMOTE_KEY_ALIAS` | Alias (ex. `zremote`) |
| `ZREMOTE_KEY_PASSWORD` | Mot de passe de la clé |

## 3. Produire l'AAB

Actions › **z6remote-beta** › *Run workflow* (ou pousser une étiquette `z6remote-v0.4.0-beta1`). Le workflow exécute les tests, signe l'AAB (code de version = numéro d'exécution), vérifie la signature et publie l'artefact `zremote-beta-aab`.

En local : `ZREMOTE_KEYSTORE=… ZREMOTE_KEYSTORE_PASSWORD=… ZREMOTE_KEY_ALIAS=… ZREMOTE_KEY_PASSWORD=… ./gradlew :app:bundleRelease`.

## 4. Google Play Console

1. Créer l'application (nom, langue par défaut français, application gratuite).
2. Fiche : textes de `fastlane/metadata/android/{fr-FR,en-US}/`, captures (artefact Roborazzi de la CI, à remplacer par de vraies captures avec boîtier), icône 512 px.
3. Contenu de l'application : politique de confidentialité (`PRIVACY.md` publiée sur une page web), section Sécurité des données : *aucune donnée collectée ni partagée*.
4. **Test interne** (jusqu'à 100 testeurs, sans examen) : importer l'AAB, ajouter la liste de testeurs, partager le lien d'inscription.
5. **Test fermé** après une semaine sans problème bloquant : groupe de photographes Z6 III (débutants et pros), notes de version de `changelogs/`.

## 5. Suivi de la bêta et critère de sortie

| Indicateur | Source | Seuil |
|---|---|---|
| Sessions sans plantage | Play Console › Android vitals, et Outils › Diagnostic des testeurs | ≥ 99,5 % |
| ANR | Android vitals | < 0,47 % (seuil Google) |
| Hypothèses H1 à H22 | `docs/phase0/findings.md` complété par les testeurs | toutes tranchées |

Retours des testeurs : Outils › Diagnostic › *Envoyer un avis* ou *Partager le rapport* (texte, sans donnée personnelle).
