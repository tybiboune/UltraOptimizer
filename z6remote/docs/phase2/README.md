# Phase 2 — outils avancés et sessions longues

**Objectif :** donner au photographe confirmé les aides et automatismes du boîtier, et tenir de longues séances (timelapse de plusieurs heures) écran éteint.

> Comme pour les phases précédentes, tout est testé contre le simulateur. Les opérations Nikon de stockage et de pose B restent à valider sur un Z6 III (H14 à H16).

## Livré

| Fonction | Implémentation | Test |
|---|---|---|
| Histogramme RVB + luminance, part écrêtée | `ImageAnalysis.histogram` sur la visée réduite à 320 px ; affiché en échelle racine carrée | `ImageAnalysisTest`, capture |
| Focus peaking (3 sensibilités) | Gradient de Sobel sur la luminance ; contours nets en rouge | idem |
| Zébras | Hachures sombres sur les zones ≥ 245 | idem |
| Intervalomètre / timelapse | `Intervalometer` à horaire fixe (vue k à t0 + k × intervalle, sans dérive) ; vue manquée si la liaison ne revient pas dans la demi-période ; départ différé ; pose B par vue ; rampe d'exposition interpolée en IL | `IntervalometerTest` (temps virtuel), `Phase2Test` (simulateur) |
| Bracketing d'exposition | 3 à 9 vues, 0,3 à 3 IL, vue centrale d'abord ; correction d'exposition en P/A/S, vitesse en M ; butées signalées ; réglage restauré même en cas d'arrêt | `Phase2Test` |
| Série de balance des blancs | `propertySeries` sur n'importe quelle propriété, valeur restaurée | `Phase2Test` |
| Pose longue (pose B) | Vitesse mise sur Bulb, `InitiateCaptureRecInMedia`, attente, `TerminateCapture` (0x920C), vitesse restaurée | `Phase2Test`, `zbench bulb` |
| Retardateur | 2, 5 ou 10 s, compte à rebours | — |
| Presets | Mémorisation des réglages modifiables, JSON versionné (kotlinx.serialization), import et export par le sélecteur de fichiers, valeur la plus proche si l'objectif diffère, vitesse convertie entre propriétés Nikon et standard | `Phase2Test` |
| Galerie du boîtier | Liste des fichiers, vignettes chargées à la demande et mises en cache, détail (dimensions, taille, date) | `ScreensTest` |
| Transferts | File d'attente, un fichier à la fois, par blocs de 1 Mio (`GetPartialObject`) ; reprise après coupure (3 tentatives) ; fichier partiel supprimé ; enregistrement dans la galerie du téléphone (`Pictures/ZRemote`, `Movies/ZRemote`) ; mode automatique Non / JPEG / Tout | `Phase2Test` (coupure en plein NEF) |
| Séance écran éteint | Session au niveau de l'application ; service de premier plan `connectedDevice` avec notification (progression, bouton Arrêter) ; verrou de veille et verrou Wi-Fi pendant les séquences et transferts uniquement | — |
| Interface | Aides visuelles activables sur la visée (Avancé), bandeau de séquence, feuille Outils (retardateur et timelapse pour tous ; bracketing, pose B et presets en Avancé), écran Galerie | `ScreensTest` (8 tests, captures Roborazzi) |

## Critère de la phase

| Critère | Résultat |
|---|---|
| Timelapse de 4 h sans interruption | ✅ en temps virtuel : 2 880 vues à 5 s, 3 coupures Wi-Fi (30 s, 2 min, 4 s) et des erreurs boîtier injectées ; la séquence va au bout, à l'heure (dernière vue à t0 + 2 879 × 5 s), et le décompte des vues manquées est exact. ⬜ sur boîtier et téléphone réels. |

## Hypothèses à valider sur boîtier

| # | Hypothèse | Vérification |
|---|---|---|
| H14 | Pose B : `InitiateCaptureRecInMedia` (sans AF) puis `TerminateCapture(0, 0)` | `zbench set 0xD100 0xFFFFFFFF` puis `zbench bulb 5` (boîtier en M) |
| H15 | `GetPartialObject` disponible en Wi-Fi ; débit mesuré | `zbench ls`, puis `zbench fetch <handle> fichier` |
| H16 | Événement ObjectAdded émis pour chaque fichier (NEF et JPEG) | `zbench events 30` pendant des déclenchements |
| H17 | Android maintient le Wi-Fi de l'appareil écran éteint avec le verrou Wi-Fi | Timelapse de 4 h réel, journal des vues manquées |

## Choix techniques

- **Pas de dérive** : l'horaire est fixé au départ ; une vue lente ou une reconnexion ne décale pas les suivantes.
- **Verrous seulement quand il le faut** : relié mais inactif, le téléphone peut dormir. Le service reste au premier plan pour que la session survive, sans vider la batterie.
- **Transferts repris depuis le début** plutôt qu'à l'octet près : plus simple et sûr ; un NEF de 25 Mo se retélécharge en quelques secondes.
- **Aides visuelles calculées sur 320 px** : coût négligeable à 15 images/s ; résolution suffisante pour l'œil sur un écran de téléphone.
