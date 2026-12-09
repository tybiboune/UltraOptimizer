# Outils : décisions de conception (revue avant tests réels)

Revue outil par outil de la page Outils : fonctionnement, problèmes, solutions retenues.
Rien n'est encore codé ; ce fichier sert de cahier des charges.

## 0. Socle commun

- **Bug corrigé d'office** : l'attente de fin de vue (10 s) coupait toute pose plus longue en « annulé ». Attente =
  durée de pose lue sur le boîtier, ×2 si réduction du bruit pose longue, + 15 s ; dépassement = vraie erreur nommée.
- **Déclencheur de l'appli pendant une série** : message « Série en cours — Arrêter ? » (plus d'appui ignoré).
- **0.1 Contrôle avant départ** (tous les outils) : vert = OK ; orange = changé par l'appli le temps de la série puis
  rétabli ; rouge = action sur le boîtier (texte exact), lancement grisé. Estimation : vues, durée, place carte, batterie.
  - 0.1a Orange : **corrigé en silence**, rétabli à la fin, une ligne dans le résumé.
  - 0.1b Place carte ou batterie insuffisante : **avertir ET bloquer** le lancement.
- **0.3 Vue ratée en pleine série** : **selon l'outil**. Timelapse et déclencheur auto : vue manquée notée, on
  continue. Bracketing, ND, empilement : 1 nouvel essai puis arrêt, résumé exact (« 5/9 vues — arrêt : carte pleine »).
- **0.4 Mise au point des séries** : **MAP verrouillée** (timelapse, bracketing, ND, déclencheur auto) : AF une fois au
  départ (aucun si déjà en MF), boîtier en MF le temps de la série, rétabli à la fin.
- **0.5 Transferts automatiques** : **suspendus pendant la série**, repris à la fin.
- **0.6 Liaison perdue** : timelapse reprend au créneau suivant ; bracketing, ND, empilement : arrêt propre, réglages
  rétablis à la reconnexion. **En plus : étudier l'intervallomètre interne du boîtier** pour les séries de plus d'1 h.
- **0.7 Réglages laissés modifiés** (appli morte en pleine série) : journal des réglages changés ; à la connexion
  suivante, **l'appli demande** avant de rétablir.
- **0.8 Outils qui lisent la visée** (déclencheur auto, double expo, pinceau) : **voile noir** (écran allumé, noir
  après 30 s) ; visée perdue malgré tout : vibration, pause, reprise au retour.
- **0.10 Fin de série ou erreur** : **vibration + son + fenêtre qui reste affichée jusqu'à fermeture**.
- **0.11a Fusion à partir de RAW seul** : **toujours pleine définition** (JPEG intégré au NEF).
- **0.11b Fusion** : **boîtier libéré** dès la dernière vue ; fusion en fond **avec un témoin de travail en cours**.
- **0.12 Niveaux** : **double expo et pinceau passent en Simple**.
- **0.13 Obturateur** : **électronique partout** (zéro usure, zéro vibration), réglé par l'appli dès la connexion,
  **sauf les modes très rapides**. Cas à risque (flash détecté, scintillement repéré sur la visée, scène Sport ou
  Animaux) : **retour automatique au mécanique, signalé discrètement** (« mécanique : flash »), électronique à nouveau
  quand le risque disparaît. À vérifier : type d'obturateur modifiable à distance, RAW 12 bits ou ISO plafonné en
  électronique, synchro flash.

## 1. Retardateur

- 1.1 Décompte : **retardateur du boîtier** (voyant avant, bip), décompte en miroir sur le téléphone ; repli sur le
  téléphone (plein écran, bips, vibration) si le boîtier refuse.
- 1.2 Vues : **1, 3 ou 5**, 3 par défaut, 1 s d'écart, AF sur la première.
- 1.3 Délais : **3, 5, 10, 20 s**.
- 1.4 AF raté : **1 nouvel AF, puis la vue part quoi qu'il arrive**.
- Aide : renvoi vers Déclencheur auto › Geste pour un selfie de groupe.

## 2. Timelapse

- Déjà couvert par le socle : AF verrouillé, poses > 10 s, ISO auto coupé (orange), transferts suspendus, carte pleine.
- 2.1 Réglage **par durées** : durée de l'événement + durée de la vidéo → intervalle et nombre calculés ; intervalle
  ajustable à la main.
- 2.2 Exposition « fixe / suit la lumière » (ex-« Jour → nuit ») **visible en Simple** ; le contrôle avant départ gère
  M et ISO auto.
- 2.3 Mode A, P ou S : **orange « risque de scintillement »** et proposition de « suit la lumière ».
- 2.4 Option « Pose B » **supprimée** : la vitesse du boîtier est prise telle quelle.
- 2.5 Pose plus longue que l'intervalle : **rouge « intervalle mini : X s »** (pose + 1 s, ×2 avec réduction du bruit)
  et bouton qui ajuste l'intervalle.
- 2.6 Nuit avec « suit la lumière » : **l'intervalle s'allonge tout seul** pour laisser poser.
- 2.7 Visée **coupée pendant la série**, dernière vue affichée, bouton pour la rallumer.
- 2.8 **Obturateur électronique forcé** le temps de la série (rétabli à la fin).
- 2.9 Départ différé : **visée coupée pendant l'attente** (pas de rappel, de conseil d'alimentation ni de décompte).
- 2.10 Fin : **aperçu vidéo proposé** (bouton dans la fenêtre de fin), ~1080p d'après les aperçus du boîtier, MP4 dans
  Images/ZRemote.
- 2.11 Cadence vidéo **au choix 24/25/30**, 25 par défaut.
- 2.12 **Pause / reprise** ; l'horaire repart du moment de la reprise.

## 3. Bracketing / HDR

- Déjà couvert par le socle : ISO auto coupé en M (orange), poses > 10 s.
- 3.1 **Bracketing intégré du boîtier en rafale si le Z6 III l'accepte à distance**, sinon l'appli vue par vue.
- 3.2 Mode S ou P : **l'appli impose le mode A** au boîtier (rétabli à la fin), sans demander de tourner le sélecteur ;
  repli sur le message « tournez le sélecteur » seulement si le boîtier refuse le changement à distance.
- 3.3 Combinaisons impossibles **grisées**, calculées d'après le réglage actuel (±5 IL de correction, butées de vitesse).
- 3.4 **HDR auto par défaut** : nombre de vues et écart conseillés d'après la dynamique mesurée sur la visée ;
  manuel toujours possible.
- 3.5 **Anti-fantôme** : zones mobiles prises dans la vue centrale.
- 3.6 Rendu **naturel seul** (les looks restent applicables ensuite).
- 3.7 Vues de plus de 30 s en M : **pose B automatique** à la durée exacte.

## 4. Pose longue

- D'office : jusqu'à 30 s, vitesse fixe du boîtier (plus précise que la pose B) ; pose B au-delà. Arrêt avant la fin :
  « Pose arrêtée à 2 min 13 s — photo gardée » (pas un échec). Attente d'écriture selon la durée (socle).
- 4.1 Hors M : **l'appli impose M**, rétabli à la fin ; message « tournez le sélecteur » seulement si refus.
- 4.2 Mise au point : **AF avant d'ouvrir, sauf si le boîtier est en MF ; s'il échoue, la pose part quand même**. En
  plus, **l'appli détecte la nuit** (visée sombre, soleil sous l'horizon) et propose **dans une fenêtre de confirmation**
  de faire elle-même le point sur l'infini (piste technique : butée infini puis réglage fin sur une étoile, netteté
  mesurée sur la visée).
- 4.3 Aides à la durée : **calcul filtre ND** (filtre choisi, vitesse mesurée sans filtre → durée) et **test haute ISO**
  de nuit (vue d'essai courte à très haute ISO → durée à l'ISO voulue, réglée).
- 4.4 Réduction du bruit pose longue : **réglage du boîtier respecté**, phase affichée (« Réduction du bruit : 1 min 40
  restantes »).
- 4.5 Durée : **crans jusqu'à 1 h + saisie libre** (min:s).
- 4.6 **Pose cumulée** dans la tuile Pose longue (« une pose / pose cumulée ») : poses de 30 s empilées sur le
  téléphone en gardant le plus clair (traînées d'étoiles, feux) ; résultat qui grandit pendant la prise.
  **Réduction du bruit coupée le temps de la série**, rétablie à la fin (sinon vue noire après chaque vue et
  traînées en pointillés).

## 5. Pose longue simulée (ex-« ND virtuel »)

- 5.1 Réglage **par effet** : « comme une pose de » 1 s, 2 s, 5 s, 10 s, 30 s, 1 min, 2 min → nombre de vues et vitesse
  calculés ; plus de plafond à 64 vues.
- 5.2 **Vitesse qui couvre l'écart** entre deux vues (ouverture et ISO ajustées) ; lumière trop forte : conseil d'un
  vrai filtre ND.
- 5.3 **Deux rendus** : « Lisser » (moyenne : eau, nuages) et « Effacer les passants » (médiane, plus lent).
- 5.4 **RAW + JPEG fine le temps de la série** si le boîtier est en RAW seul (fusion depuis les JPEG, NEF gardés sur la
  carte), rétabli à la fin. Vaut aussi pour HDR et empilement.
- 5.5 **Aperçu qui se lisse en direct** pendant la prise (aperçus du boîtier), pleine définition ensuite.
- 5.6 Nom : **« Pose longue simulée »**.

## 6. Double exposition (exposition multiple)

- **Première image** : choisie (galerie de l'appli, photos du téléphone) ou « prise maintenant » ; dans ce dernier cas
  la visée s'ouvre et **c'est l'utilisateur qui déclenche** (plus de prise immédiate au choix de l'option).
- 6.1 « Appliquer les réglages à la visée » **activé en silence** le temps de l'outil (aperçu fidèle), rétabli à la fin.
- 6.2 Silhouette par **détourage IA** quand une personne est détectée ; seuil de luminosité pour le reste.
- 6.3 **Nombre total de vues choisi au départ** (2, 3…). Montage cumulé affiché sur la visée au fil des prises (aperçu
  basse définition), calcul final en haute définition à la fin de la série.
- 6.4 **Toutes les commandes à tous les niveaux** (5 modes, seuil, inversion, opacité, réinitialiser).
- 6.5 **Calque au choix** : bouton « échanger » pour déplacer soit l'image déjà prise, soit la visée.
- 6.6 **Placement et mode de fusion propres à chaque vue**.
- 6.7 Fin : **« Reprendre la dernière vue »** dans la fenêtre de résultat (refaire la dernière sans perdre les autres).

## 7. Déclencheur automatique

- Aide d'office : de nuit, la détection de mouvement ne voit rien ; piège de plusieurs heures : alimenter le boîtier.
- 7.1 **Zone de détection dessinée** sur la visée (mouvement, éclair) ; cadre entier par défaut.
- 7.2 **Jauge en direct** : niveau mesuré et ligne de seuil déplaçable au doigt (remplace les crans 1 à 5).
- 7.3 **Mode essai** (« Essayer » à côté de « Lancer ») : détections montrées (flash à l'écran, bip) sans photo.
- 7.4 Mouvement, éclair, son : **1, 3 ou 5 vues par détection**, 1 par défaut.
- 7.5 **Capture avant déclenchement** du Z6 III (C30, JPEG) le temps de la série si elle est pilotable à distance ;
  rétabli à la fin. Mouvement, éclair, son, visages, geste.
  *État (déc. 2026) : codes trouvés, commande du tampon encore inconnue.*
  - *Mode de déclenchement (0x5013) d'un Z6 III, relevé par gphoto2 : 1, 2, 0x8010, 0x8011, 0x8019, 0x811E, 0x813C,
    0x8178. Ce sont 8 valeurs pour 8 modes (S, CH, CL, retardateur, CH étendu, C30, C60, C120). Les modes C valent
    0x8100 + vues/s (0x1E = 30, 0x3C = 60, 0x78 = 120). Le Z5 II (C15, C30) annonce 0x810F et 0x811E.*
  - *Durées (SDK Nikon, repris par libgphoto2, NINA et Ekrynox), en dixièmes de seconde :*
    - *avant l'appui (0x1D025) : 0 (non), 3, 5, 10 ;*
    - *après l'appui (0x1D026) : 10, 20, 30, 0xFFFFFFFF (max).*
  - *Autres codes du SDK : état du tampon 0x1D05D (PreCaptureState), qualité des modes C 0x1D05C (ImageQualityHSFC).*
  - *Reste à essayer sur le boîtier :*
    - *qu'un mode C se règle par la liaison ;*
    - *qu'InitiateCaptureRecInMedia (0x9207) y lance la rafale avec le tampon ;*
    - *qu'il existe un équivalent du demi-appui, qui remplit le tampon. Le SDK cite « PreCaptureAsync », sans code PTP
      publié.*
  - *Sources : gphoto-devel « Nikon Z6III support » (juil. 2024), « Support for Nikon Z5II » (juin 2025) ;
    libgphoto2 `camlibs/ptp2/ptp.h` ; NINA `NikonNativeEnums.cs` ; Ekrynox `nikon_enum.hpp`.*
- 7.6 Éclair de nuit : **poses courtes enchaînées** (1 à 4 s), tout est gardé, **les vues avec un éclair sont marquées**
  dans la galerie.
- 7.7 Visages et geste : **AF à chaque vue** (détection du sujet) + capture avant déclenchement (pas de retard) ;
  **rafale de 5 vues sur 1 s** à chaque détection.
- 7.8 Visages « tous » : **après 10 s, la vue part au meilleur moment** ; toujours 5 vues sur 1 s.
- **Séries à « meilleure photo »** (visages, geste ; mécanisme commun réutilisable) :
  - une analyse IA de la série choisit LA meilleure photo (yeux ouverts, sourires, netteté) ;
  - la galerie ne montre qu'elle, en vignette (badge série) ;
  - en ouvrant la photo, toute la série se parcourt ; l'utilisateur peut désigner une autre photo « préférée » ;
  - suppression depuis la galerie : confirmation qui annonce « x photos », avec le choix **supprimer toute la série**
    ou **ne garder que la préférée** (choisie par l'IA ou par l'utilisateur).

## 8. Pinceau lumineux

- Aide de la tuile corrigée d'office (elle décrit encore l'ancien mode).
- 8.1 **Placement** :
  1. calcul théorique d'après la focale et la taille du dessin : « placez-vous à environ x m de l'appareil » ;
  2. **calage par la visée** : avant la prise, le téléphone affiche la visée du boîtier en direct avec la figure en
     superposition et le point de départ mis en avant ; le peintre, face à l'objectif, y cale la lumière de son
     téléphone. Piste technique : pendant le calage l'écran regarde le peintre, c'est la **torche (dos du téléphone)**
     que le boîtier voit et que l'appli repère dans la visée ; puis on retourne le téléphone pour peindre.
- 8.2 **Vue test** de quelques secondes (on agite le téléphone) ; l'appli mesure la trace et ajuste ISO et ouverture.
  **Avant de la lancer, explication claire de ce qui va se passer.**
- 8.3 **Ambiance mesurée** avant la pose : fond trop clair pour la durée prévue → orange, l'appli propose de fermer
  l'ouverture ou de baisser l'ISO.
- 8.4 Mode « autre lampe » **gardé à tous les niveaux**.

## 9. Empilement de mises au point

- 9.1 Plage par **points A et B** : toucher le point le plus proche (AF), puis boutons de mise au point de l'appli
  (loupe, peaking) jusqu'au plus loin ; l'appli compte les pas entre les deux.
- 9.2 **Écart auto mesuré** : avant la série, l'appli déplace un peu la mise au point et mesure sur la visée de combien la
  zone nette avance ; elle en déduit l'écart et le nombre de vues.
- 9.3 **Décalage de mise au point intégré du boîtier si pilotable à distance**, sinon l'appli vue par vue.
  *État (déc. 2026) : non pilotable d'ici. Aucune commande connue ne lance la prise de vue avec décalage de mise au
  point (la sonde ne voit que le menu des prises de vue spéciales) : l'appli prend la série vue par vue, de B vers A.*
- 9.4 **Obturateur électronique forcé** le temps de la série (exposition laissée telle quelle).

## 10. Scènes et préréglages

- 10.1 Mode refusé à distance : **la scène s'adapte au mode du boîtier** en gardant son intention (Sport en A : ouverture
  max + ISO auto, vitesse mini 1/1000 ; en M : 1/1000 + ISO auto).
- 10.2 Les scènes **règlent l'ISO auto, l'ISO maxi et la vitesse mini** (Sport : auto, 1/1000 ; Faible lumière : auto
  jusqu'à 12800, 1/60 ; Paysage : ISO de base).
- 10.3 Contenu ajouté : **rafale** (Sport, Animaux en continu H ; autres vue par vue), **Picture Control** (Portrait,
  Paysage, Auto), **mesure** (Portrait : pondérée centrale ou visage ; autres : matricielle), **stabilisation** (VR
  partout, Sport pour Sport et Animaux).
- 10.4 Préréglages **étendus** : + ISO auto et limites, zone AF, détection du sujet, rafale, mesure, Picture Control,
  qualité d'image, VR.
- 10.5 **Une seule liste « Réglages prêts »**, à tous les niveaux : scènes intégrées puis préréglages, avec « Enregistrer
  l'état actuel ».
- 10.6 **Pastille du réglage actif** sur la visée, effacée dès qu'un réglage change.

## 11. Outils Pro

- 11.1 Scénarios (séquenceur) : **supprimés** (les outils couvrent les besoins).
- 11.2 Studio : **fichiers de séance montrés dans l'onglet Téléphone**, groupés par séance (nom, nombre de fichiers).
  D'office : la séance prime sur le transfert automatique tant qu'elle est ouverte, et l'écran l'indique.
- 11.3 Envoi Studio : **FTP et SMB gardés tels quels**.
- 11.4 Plusieurs boîtiers : **découverte automatique** sur le réseau, **réglages copiés** (exposition, balance des blancs
  du boîtier principal) avant de déclencher, **écart de synchronisation mesuré** et affiché.
- 11.5 Bluetooth : **retiré de la page Outils**, accessible seulement depuis le Diagnostic.
- 11.6 Restauration : **aperçu des réglages qui diffèrent** (actuel → sauvegardé), puis « Restaurer ».

## 12. Réglages de la page

- 12.1 Priorité des commandes **automatique** : prise par un outil quand il doit imposer des réglages, rendue ensuite ;
  molettes libres le reste du temps. Réglage retiré de la page. Le mode P/S/A/M peut rester tenu par le sélecteur
  même en priorité téléphone : les replis « tournez le sélecteur » restent indispensables.
- 12.2 Transfert automatique : **Non / JPEG réduit (~2 Mpx) / JPEG / Tout**.
- 12.3 Ce réglage **seulement dans la galerie** (onglet Carte).
- 12.4 Géolocalisation : **position envoyée aussi au boîtier** si le Z6 III l'accepte par la liaison de l'appli (fichiers
  de la carte, NEF compris) ; sinon JPEG du téléphone seulement.
  *État (déc. 2026) : repli. Aucune commande PTP connue (Nikon, libgphoto2) n'envoie de position au boîtier par la
  liaison Wi-Fi ; Nikon la passe par SnapBridge en Bluetooth. La position est inscrite dans les JPEG enregistrés sur le
  téléphone ; les fichiers de la carte ne sont pas modifiés.*
- 12.5 **Pages séparées** : « Outils » = prise de vue et réglages prêts ; « Réglages de l'appli » = niveau,
  géolocalisation, diagnostic (avec le Bluetooth), mise à jour, à propos.

## 13. Loupe de mise au point

Maquette `maquettes/loupe-mise-au-point.html`. À tout moment, sans menu :

- 13.1 **Écarter deux doigts** sur la visée ouvre la loupe sur le point AF ; un cran par écart (25, 50, 100, 200 %).
  Pincer redescend jusqu'à la vue entière. **Deux touchers** : 100 % à l'endroit touché ; deux encore : vue entière.
  Pas de double toucher quand le toucher déclenche (sinon il retarderait la prise).
- 13.2 Zoom **du boîtier** (vrais pixels du capteur, réglage `LV_ZOOM_RATIO`). Refusé, ou en démo : l'appli agrandit
  l'image de visée (« téléphone » sur le cran).
- 13.3 **Glisser un doigt** dans la loupe déplace la zone agrandie ; le point AF suit, sans autofocus.
- 13.4 **Mini-carte** (où l'on est dans le cadre) ; la toucher revient à la vue entière. Le cran se touche : 100 ⇄ 200 %.
- 13.5 **Bague** au bas de l'image : lent = pas fins, rapide = grands pas, lancée = élan. Boîtier en AF : passé en MF à
  la première touche de la bague, mode AF rétabli en fermant la loupe.
- 13.6 **Touches de volume**, loupe ouverte : mise au point (+ loin, − près ; tenues : pas moyens) au lieu du
  déclenchement.
- 13.7 Peaking : celui des aides de visée, inchangé par la loupe. On déclenche loupe ouverte ; la loupe reste.

## À vérifier sur le Z6 III (conditionne plusieurs décisions)

Chaque point a son repli prévu ; l'essai du boîtier (Réglages de l'appli › Diagnostic › Tester le boîtier, maquette
`maquettes/sonde-boitier.html`) les tranche au premier essai réel :

- **Lecture** (toujours) : ~1 300 codes de réglages essayés un à un ; rien ne change sur le boîtier.
- **Écritures réversibles** : mode, déclenchement, retardateur, bracketing, qualité, réduction du bruit reçoivent une
  autre valeur permise, relue, puis la valeur d'origine (relue elle aussi). « Oui » seulement si la valeur relue est
  celle écrite. L'obturateur silencieux est basculé un instant (RAW et ISO relus).
- **Priorité** : le téléphone prend la main, écrit la correction d'exposition, rend la main et réessaie : on sait si
  le boîtier verrouille ses réglages quand il a la priorité. La priorité est remise comme avant à la fin.
- **Avec photos** (décoché d'office, confirmé) : une vue simple (fichiers par vue), une commande en rafale L, une en
  rafale H, un bracketing en rafale ; on compte les fichiers créés. **Toutes les vues de test sont effacées de la
  carte** (repérées par différence avant / après) et jamais copiées sur le téléphone : pendant l'essai, et 3 s après,
  ni transfert automatique, ni version au look, ni galerie, ni vignette. Celles qui résistent à l'effacement sont
  nommées dans les résultats. Les vues de la mesure de l'enchaînement sont effacées de même.
- Arrêt, erreur ou liaison perdue : tout réglage touché est rétabli, la liste des rétablis est affichée.
- **Proposé à la connexion** (`maquettes/sonde-memoire.html`) quand ce boîtier (modèle et numéro de série) n'a
  jamais été essayé sur cette liaison (première connexion, ou appli installée avant l'essai), ou que son firmware a
  changé depuis : carte en verre sur la visée, « Tester » lance l'essai complet, vues de test comprises, après une
  confirmation. « Plus tard » : reproposé à la connexion suivante ; « Ne plus proposer pour ce boîtier » : jamais.
- **Enregistré sur le téléphone**, un essai par boîtier et liaison (Wi-Fi, USB), rechargé à la connexion suivante du
  même boîtier par la même liaison ; un essai arrêté n'est pas gardé. La même série d'essais en Wi-Fi et en USB : la
  page montre d'abord les différences (réponses, nombre de vues, réglages trouvés ou modifiables d'un seul côté).
- **Essais versionnés** (`CapabilityProbe.VERSION`, à monter à chaque changement de la reconnaissance des codes :
  essai ou code ajouté, modifié, retiré). Un essai enregistré avec une version plus ancienne fait reproposer **toute la
  batterie** à la connexion suivante (« Nouveaux essais du boîtier dans l'appli », nouveautés nommées), même si le
  boîtier avait été refusé : « Ne plus proposer » ne vaut que jusqu'à la version suivante.
- **Capture haute vitesse+ et pré-déclenchement** (version 2, 7.5, 7.7) :
  - écriture : un mode C (C30 d'abord) écrit et relu, puis le pré-déclenchement (0x1D025) écrit dans ce mode ; tout est
    rétabli ;
  - avec photos : en C30, 1 s de tampon et 1 s après l'appui, une commande de prise. On compte les vues : la rafale
    part-elle d'ici, les vues d'avant l'appui sont-elles là ?
  - puis AfDrive (0x90C1), tenu 1,5 s, en guise de demi-appui, et une commande de prise. Des vues en plus (au moins une
    demi-seconde de tampon) disent qu'il remplit le tampon. L'état du tampon (0x1D05D) est relevé avant et après.
    AfDriveCancel le relâche ;
  - toutes ces vues (JPEG, ~30 et ~60) sont effacées de la carte comme les autres.

- Changement du mode P/S/A/M à distance (3.2, 4.1, 10.1) ; prise et rendu de la priorité des commandes (12.1).
- Mode de déclenchement et délai du retardateur du boîtier (1.1).
- Ce que fait une commande de prise en continu L/H (0.1).
- Bracketing intégré en rafale (3.1).
- Capture avant déclenchement C30/C60/C120 (7.5, 7.7).
- Décalage de mise au point intégré (9.3).
- Intervallomètre interne (0.6).
- Obturateur électronique / mode silencieux (2.8, 9.4).
- « Appliquer les réglages à la visée » (6.1).
- Réduction du bruit pose longue, lisible (4.4, socle).
- Loupe de mise au point (13) : zoom de visée du boîtier accepté par la liaison, et zone agrandie qui suit le point AF
  quand on le déplace (H29). Repli : loupe du téléphone.
- Envoi de la position au boîtier (12.4).
- Qualité d'image modifiable (RAW + JPEG fine, 5.4).
- Place libre sur la carte (0.1).

## Suite

Maquettes HTML des écrans qui changent (validation), puis code bloc par bloc avec CI.
