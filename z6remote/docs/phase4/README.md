# Phase 4 — finition et bêta fermée

**Objectif :** une application stable, traduite, intégrée au système, prête pour une bêta fermée sur Google Play.

## Livré

| Volet | Implémentation | Vérification |
|---|---|---|
| Robustesse | Tests à données aléatoires (fuzzing) de tous les décodeurs : datasets PTP, paquets PTP/IP, JPEG, XMP, LUT, presets, scénarios, sauvegardes. Simulateur « chaos » : coupures, trames corrompues, réponses « occupé », latence, reproductibles par graine | `FuzzTest`, `PacketFuzzTest`, `ParserFuzzTest`, `XmpFuzzTest`, `RobustnessTest` |
| Défaut corrigé par le fuzzing | Insertion XMP dans un JPEG dont un segment annonce une longueur excessive : IndexOutOfBounds → refus propre ; lecture XMP tolérante | `XmpFuzzTest` |
| Diagnostic | Rapporteur de plantage local (aucun envoi automatique) : compte des sessions et des plantages, taux sans plantage, 10 derniers rapports, partage manuel ; écran Diagnostic et « Envoyer un avis » | `FinishingTest` |
| Langues | Interface en anglais (par défaut) et en français : 234 chaînes Android générées depuis une table unique (`tools/i18n`), contrôles de cohérence (paramètres, « % », espaces de début et de fin) ; textes du cœur dans le catalogue `Tr` ; choix de langue par application (Android 13+) | `TrTest`, `ScreensTest` (fr et en) |
| Défaut corrigé | Espaces de début de chaîne supprimés par Android (« 137 fichier(s)· envoi ») : chaînes concernées entre guillemets | `ScreensTest` |
| Widget | Widget Glance : modèle, batterie, bouton Déclencher ; mis à jour à chaque changement d'état | `FinishingTest` (Glance) |
| Tuile | Réglages rapides : déclencher sans ouvrir l'application | compilation, lint |
| Bluetooth | Découverte BLE des boîtiers Nikon (identifiant constructeur 0x0399 ou nom), exploration GATT partageable : outil de recherche pour le réveil et le déclenchement à distance | `NikonBle` |
| Tablette | Deux volets (phase 3) | capture `tablette.png` |
| Bêta | Version 0.4.0-beta1, signature par variables d'environnement, workflow `z6remote-beta` (tests, AAB signé, vérification), fiches Play fr/en, politique de confidentialité, mode opératoire | AAB signé localement avec une clé de test, `jarsigner -verify` |

## Critère de la phase

| Critère | Résultat |
|---|---|
| ≥ 99,5 % de sessions sans plantage | ✅ sur simulateur perturbé : **500 sessions, 100 % sans plantage**, aucune exception non rattrapée, aucune opération bloquée ; 38 connexions refusées proprement sous perturbation. ⬜ en bêta réelle : Android vitals et Diagnostic des testeurs (voir `docs/beta`). |

## Hypothèses ajoutées

| # | Hypothèse | Vérification |
|---|---|---|
| H21 | Les boîtiers Nikon annoncent l'identifiant constructeur Bluetooth 0x0399 | Outils › Bluetooth › Rechercher, boîtier en mode SnapBridge |
| H22 | Le service GATT de SnapBridge permet le réveil et le déclenchement | Outils › Bluetooth › Explorer, puis capture HCI Android (journal Bluetooth) pendant un déclenchement SnapBridge |

## Non retenu

- Écran externe (Presentation) : reporté, la mise en page tablette couvre l'usage principal.
- Envoi automatique des rapports de plantage : écarté par choix de confidentialité ; Android vitals de Google Play suffit pendant la bêta.
