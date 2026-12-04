# Phase 5 — distribution directe en APK

**Objectif :** une APK à installer directement sur le téléphone, sans Play Store, qui se met à jour par-dessus, et qu'on peut essayer avant même d'avoir le boîtier en main.

## Livré

| Volet | Implémentation | Vérification |
|---|---|---|
| APK signée | Version 0.5.0 (code 5), R8, signature v2/v3 par une clé dédiée tenue hors du dépôt (public) | `apksigner verify --print-certs` |
| Mises à jour | Outils › Diagnostic › *Rechercher une mise à jour* : lecture des Releases GitHub (étiquette `z6remote-v…`, APK `zremote-<version>-<code>.apk`), téléchargement par le navigateur, installation par-dessus. Contact de GitHub uniquement sur demande | `Phase5Test` (lecture des releases : brouillons et autres projets ignorés) |
| Publication | Workflow `z6remote-apk` : à chaque étiquette, tests, APK signée, vérification, Release avec l'APK | à la première étiquette, une fois les secrets ajoutés |
| Mode démo | Z6 III simulé dans l'application (127.0.0.1) ; rendu des images par Bitmap Android (le simulateur JVM utilise AWT, absent d'Android) ; bouton sur l'écran de connexion | `Phase5Test` : rendu, session de bout en bout (visée, réglage, déclenchement, galerie) |
| Play Store retiré | Workflow AAB, fiches Play et guide bêta supprimés | — |
| Installation | `docs/install` : sources inconnues, Play Protect, mises à jour, gestion de la clé | — |

## Points d'attention

- **Même clé pour toutes les versions** : sinon Android refuse la mise à jour.
- **Clé hors du dépôt** : le dépôt est public ; quiconque détiendrait la clé pourrait signer une fausse mise à jour.
