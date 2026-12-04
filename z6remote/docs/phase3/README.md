# Phase 3 — outils pro

**Objectif :** couvrir les usages professionnels : vidéo, empilement de mises au point, automatismes programmables, séances studio avec livraison réseau, plusieurs boîtiers, tablette.

> Testé contre le simulateur et, pour l'envoi réseau, contre de vrais serveurs FTP (Apache MINA) et SMB (Samba). Les opérations Nikon de vidéo et de mise au point motorisée restent à valider sur un Z6 III (H18 à H20).

## Livré

| Fonction | Implémentation | Test |
|---|---|---|
| Niveau Pro | Troisième niveau d'interface (Simple / Avancé / Pro) | `ScreensTest` |
| Vidéo | Démarrage et arrêt (0x920A / 0x920B), visée activée au besoin, chronomètre REC | `Phase3Test`, capture |
| Fausses couleurs | Plages repères en % IRE (bouché, ombres, gris 18 %, peau, hautes lumières, écrêté) | `ColorToolsTest`, capture |
| LUT 3D (.cube) | Lecture Adobe/Resolve (taille, domaine), interpolation trilinéaire : aperçu étalonné d'un profil plat (N-Log) | `ColorToolsTest` |
| Empilement de mises au point | MfDrive (0x9204) entre les vues, sans AF, pause de stabilisation, arrêt propre à la butée, retour au point de départ même si interrompu | `Phase3Test` |
| Séquenceur | Scénarios JSON : déclencher, attendre, régler, attendre une heure, lever/coucher du soleil (NOAA), mouvement, éclair, bracketing, empilement, répéter (y compris sans fin) ; erreur localisée (« Étape 2.1/1 ») ; modèles prêts à l'emploi, import et export | `SequencerTest` (temps virtuel) |
| Piège photo, orage | Détecteurs sur grille 32×24 de luminance : mouvement (part de cellules modifiées, bruit ignoré), éclair (saut au-dessus de la moyenne glissante) | `ColorToolsTest`, `SequencerTest` |
| Studio | Séance dans Téléchargements/ZRemote/<séance> : vérification de taille, renommage par modèle ({session}, {n:0000}, {name}, {date}, {time}), XMP intégré au JPEG (auteur, copyright, description, mots-clés, note), .xmp à côté des RAW, journal.csv avec réglages, reprise de numérotation, rapprochement avec la carte | `StudioTest`, `StudioSessionSimTest` |
| Livraison réseau | FTP/FTPS (commons-net) et SMB 2/3 (smbj), écriture sous nom temporaire puis renommage, file avec nouvelles tentatives espacées, renvoi des échecs | `UploadTest` (serveurs réels) |
| Plusieurs boîtiers | Mode routeur : boîtiers supplémentaires par adresse IP, déclenchement synchronisé (commandes libérées ensemble), réglage commun ; un boîtier perdu n'empêche pas les autres | `Phase3Test` (3 simulateurs) |
| Sauvegarde des réglages | Toutes les propriétés modifiables (standard et Nikon) en JSON ; restauration avec rapport | `Phase3Test` |
| Tablette | Deux volets dès 720 dp en paysage : visée à gauche, commandes à droite | capture `tablette.png` |

## Critère de la phase

| Critère | Résultat |
|---|---|
| Séance studio de 500 images sans perte | ✅ sur simulateur : 500 vues, 6 coupures Wi-Fi, 20 événements « nouveau fichier » perdus volontairement ; le rapprochement avec la carte les rattrape. 500 fichiers numérotés sans trou, XMP présent, journal complet, 500 envois réussis. ⬜ sur boîtier réel. |

## Hypothèses à valider sur boîtier

| # | Hypothèse | Vérification |
|---|---|---|
| H18 | MfDrive (0x9204) : sens 1 = proche, 2 = infini, pas moteur ; 0xA00C en butée | `zbench mf far 500`, puis répéter jusqu'à la butée |
| H19 | Vidéo : 0x920A / 0x920B avec visée active | `zbench movie 5` |
| H20 | Les propriétés vidéo (cadence, définition, N-Log) sont exposées comme propriétés Nikon 0xD… | `zbench props` en mode vidéo |

## Choix techniques

- **« Sans perte » par rapprochement, pas seulement par les événements** : les événements PTP peuvent se perdre lors d'une coupure ; en fin de séance, ou à la demande, la carte est comparée au dossier (nom d'origine et taille) et les manquants sont retransférés.
- **Envoi atomique** : un fichier n'apparaît sur le serveur qu'une fois complet (nom temporaire, puis renommage).
- **Module `core:studio` séparé** : les dépendances FTP et SMB n'alourdissent pas le cœur, qui reste testable seul.
- **Mots de passe en mémoire seulement** (Wi-Fi, FTP, SMB), jamais enregistrés.
- **Non retenu dans cette phase** : déclencheur sonore (micro), sortie sur écran externe, notation et tri des images sur le téléphone. Ce sont des pistes pour la suite.
