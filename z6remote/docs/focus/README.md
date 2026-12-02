# Mise au point et suppression (0.6.0)

## Livré

| Volet | Implémentation | Vérification |
|---|---|---|
| Panneau de mise au point | Bouton ◎ sous la visée (résumé « AF-C · Suivi 3D · Personnes ») ouvrant trois questions : le sujet bouge-t-il (AF-S, AF-C, MF ; AF-F et AF-A en Avancé/Pro), où faire le point (zones illustrées, 5 essentielles puis « Tous les modes »), que reconnaître (Auto, Personnes, Animaux, Oiseaux, Véhicules, Avions, Désactivée). Seules les valeurs énumérées par le boîtier sont proposées | `ScreensTest.miseAuPoint`, captures `mise_au_point*.png` |
| Toucher la visée | AF : place le collimateur puis fait le point ; zones de suivi : accroche le sujet touché ; MF : place seulement le collimateur | `FocusTest` |
| MF motorisée | Six pas (±40, ±200, ±1000), butées signalées, peaking activable dans le panneau | `FocusTest`, `ScreensTest.miseAuPointManuelle` |
| Zone AF du boîtier | Lue dans l'en-tête de chaque image de visée et dessinée : orange pendant la recherche, verte quand l'AF-C tient le sujet | `FocusTest`, capture `camera_af.png` |
| Scènes du mode Simple | Chaque scène règle aussi l'AF : Auto (AF-A/AF-S, zone auto, détection auto), Portrait (AF-C, zone auto, personnes), Paysage (AF-S, point unique, détection désactivée), Sport (AF-C, suivi 3D, auto), Animaux (nouvelle : S 1/1000, AF-C, zone auto, animaux), Basse lumière (AF-S, zone large L) ; repli sur le choix suivant si une valeur manque | `FocusTest` |
| Galerie | Appui long pour sélectionner, « Tout », « Supprimer » avec confirmation ; suppression aussi depuis la fiche d'une photo ; refus motivés (fichier protégé, carte verrouillée) ; fichiers en cours de transfert épargnés | `FocusTest`, `ScreensTest.galerieSelectionEtSuppression` |
| Mode démo | La balle est un sujet de test : elle se déplace (une boucle en 10 s environ) et s'approche ou s'éloigne. Le simulateur applique la mise au point : flou hors de la profondeur nette, suivi en AF-C, accroche en suivi 3D, AF à la zone automatique | `FocusTest` |

## Hypothèses ajoutées

Le simulateur applique les mêmes hypothèses que l'application : il prouve que l'application est cohérente, pas que le Z6 III répond ainsi.

| # | Hypothèse | Vérification |
|---|---|---|
| H23 | Réglages AF : 0xD061 (asservissement : 0 AF-S, 1 AF-C, 2 AF-F, 3-4 MF), 0xD05D (zone : 0 auto, 1 large L, 2 point unique, 3 suivi du sujet, 4 point sélectif, 5 large S, 6-8 dynamique S/M/L, 9 suivi 3D, 10-11 C1/C2), 0x1D005 (détection : 0 auto, 1 personnes, 2 animaux, 3 véhicules, 4 avions, 5 oiseaux, 6 désactivée) ; repli sur 0x500A si 0xD061 manque | `zbench inventory` : la colonne « forme » affiche « valeur=libellé supposé » pour ces codes ; comparer avec les menus du boîtier en changeant le réglage sur l'appareil |
| H24 | En-tête de visée Nikon gros-boutiste : image entière en 4-7, zone AF (largeur, hauteur, centre) en 16-23, recherche en cours en 30 | `zbench liveview` : affiche la zone lue et enregistre `lv_header.bin` ; si l'en-tête diffère, rien n'est dessiné (pas d'affichage faux) |
