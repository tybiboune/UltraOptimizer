# ZRemote 0.5.1

- Correction : fermeture immédiate au lancement (version release). R8 en mode strict retirait le constructeur
  de la base de WorkManager (utilisée par le widget), instanciée par réflexion au démarrage.
- Correction : fermeture possible au démarrage d'une connexion (service de premier plan arrêté avant d'être déclaré).
- Correction : mode démo — création du boîtier simulé hors du fil principal (plus de blocage), écoute en IPv4.
- Nouveau : après un plantage, écran de secours au lancement suivant, avec le rapport à partager.
- Vérifié sur émulateur Android 14 avec l'APK signée : démarrage, mode démo, visée, niveau Pro, déclenchement, galerie.

# ZRemote 0.5.0

- Distribution directe en APK signée, sans Play Store ; mises à jour par-dessus (Outils › Diagnostic › Rechercher une mise à jour).
- Mode démo : un Z6 III simulé dans l'application pour tout essayer sans boîtier.
- Toutes les fonctions des phases 1 à 4 : visée, mise au point par toucher, PASM et scènes, aides visuelles, timelapse, bracketing, pose B, presets, galerie et transferts, vidéo, LUT, empilement, séquenceur, studio (XMP, FTP/SMB), plusieurs boîtiers, widget, tuile, interface en français et en anglais.
