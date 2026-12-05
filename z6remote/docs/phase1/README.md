# Phase 1 — MVP

**Objectif :** piloter l'essentiel depuis le téléphone, avec deux niveaux d'interface. Connexion, visée en direct, mise au point par toucher, déclenchement, réglages PASM (mode Avancé) et scènes (mode Simple).

> Tout est développé et testé contre le simulateur. Les codes Nikon (opérations, propriétés, paramètres) viennent de libgphoto2 et restent à confirmer sur un Z6 III réel (voir la phase 0).

## Livré

| Fonction | Implémentation | Test |
|---|---|---|
| Connexion Wi-Fi au point d'accès de l'appareil | `WifiConnector` (`WifiNetworkSpecifier`, réseau réutilisé tant qu'il n'est pas perdu) | à valider sur téléphone |
| Session et reconnexion automatique | `CameraController` : boucle de connexion, délai doublé à chaque essai, abandon après N tentatives ; aucune nouvelle tentative si la première connexion échoue | `CameraControllerTest` |
| Surveillance de la liaison | GetEvent toutes les 500 ms (Nikon), sinon battement de cœur toutes les 2 s | idem |
| Miroir des réglages | Propriétés rechargées sur l'événement DevicePropChanged (canal d'événements ou GetEvent) ; un changement de mode recharge tout | idem |
| Visée | Flux `liveView()` à la demande : seule l'image la plus récente est gardée, reprise après reconnexion, arrêt propre | idem, ≥ 15 images/s exigées |
| Mise au point par toucher | `ChangeAfArea(x, y)` puis `AfDrive`, échec signalé (OutOfFocus) | idem |
| Déclenchement | `InitiateCaptureRecInMedia`, latence de la commande mesurée, attente que le boîtier soit prêt | idem, < 300 ms exigées |
| Mode Avancé | Puces Mode / Ouverture / Vitesse / ISO / Correction / Balance / AF, sélecteur de valeurs, crans ±, réglages en lecture seule signalés | `ScreensTest` (Robolectric) |
| Mode Simple | Scènes Auto, Portrait, Paysage, Sport, Basse lumière ; valeur autorisée la plus proche ; rapport des étapes non appliquées (ex. mode fixé par la molette) | `CameraControllerTest`, `ScreensTest` |
| Ergonomie | Boutons de volume pour déclencher, écran maintenu allumé, retour haptique, grille des tiers, thème sombre | — |

## Critères du MVP

| Critère | Simulateur | Boîtier réel |
|---|---|---|
| Visée ≥ 15 images/s | ✅ (> 100 images/s en local) | ⬜ |
| Déclenchement < 300 ms (commande) | ✅ | ⬜ |
| Reconnexion automatique | ✅ (coupure simulée, visée reprise) | ⬜ |

## Hypothèses supplémentaires à valider sur boîtier

| # | Hypothèse | Repli prévu |
|---|---|---|
| H9 | Les coordonnées de `ChangeAfArea` sont exprimées dans le repère de l'image de visée | Facteur d'échelle configurable une fois mesuré |
| H10 | La vitesse est exposée par la propriété Nikon 0xD100 (numérateur << 16 \| dénominateur) | Propriété standard 0x500D, gérée automatiquement |
| H11 | Les événements passent par GetEvent plutôt que par le canal PTP/IP | Les deux voies sont gérées |
| H12 | Le mode d'exposition est en lecture seule (molette) | Les scènes l'indiquent et appliquent le reste |
| H13 | Les paramètres de 0x9207 sont 0xFFFFFFFE (AF) / 0xFFFFFFFF (sans AF), 0 (carte) — corrigé d'après libgphoto2 (ptp_nikon_capture2), l'inverse avait été supposé | Repli sur InitiateCapture standard |

## Essayer sans boîtier

1. Sur un PC du même réseau Wi-Fi que le téléphone : `./gradlew :tools:simulator:installDist && tools/simulator/build/install/simulator/bin/simulator` (écoute sur le port 15740, toutes interfaces).
2. Dans l'app : SSID vide, adresse IP = celle du PC, puis Connecter.

## Constat technique

Sans `TCP_NODELAY` côté répondeur, la visée tombait à 13 images/s en local : chaque image part en 3 ou 4 écritures, et l'algorithme de Nagle combiné à l'ACK retardé ajoute environ 40 ms par image. Le client active `TCP_NODELAY` ; si un vrai boîtier se comporte comme le simulateur d'avant la correction, la cadence sera limitée de la même manière. À surveiller lors des mesures de H5.
