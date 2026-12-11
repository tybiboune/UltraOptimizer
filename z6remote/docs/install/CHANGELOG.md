# Version suivante (en cours)

- **Suivi du sujet touché : reconnu, et le boîtier réglé en conséquence**. En Suivi 3D ou suivi du sujet, le sujet
  touché est reconnu sur le téléphone, hors ligne (RF-DETR-Nano, sur le GPU) : personne, animal, oiseau, véhicule,
  avion. Le suivi prend le profil de mouvement du sujet et la **détection de sujet du boîtier** est réglée sur le type
  reconnu (oiseau → animal, avion → véhicule si le boîtier ne les propose pas). Suivi plus sûr : sujets rapides, flous,
  masqués un instant (trajectoire prolongée), leurres et décors qui ressemblent au sujet. Banc de 25 scènes de suivi ;
  reconnaissance mesurée sur 890 objets de COCO : 96 % de bons types.

- **Guide des menus : navigation au doigt**. Sur l'écran simulé du boîtier, glisser vers le haut ou le bas parcourt
  la liste (ou les menus sur la colonne d'icônes), vers la gauche ouvre la ligne, vers la droite revient en arrière.

- **Sony : toutes les commandes de l'appareil**. Mise au point au demi-appui (toucher de la visée, AF-ON, retardateur :
  point trouvé ou non selon l'appareil), vidéo (bouton d'enregistrement du mode Pro), retardateur de l'appareil
  (cadence « retardateur », délai 2, 5 ou 10 s), balance des blancs en Kelvin (2500 à 9900 K), point AF au toucher
  sur les appareils qui l'ont.

- **Sony : modes de prise de vue simulés, appareil laissé en M**. Sélecteur de l'appareil sur M : le mode de la
  bande d'exposition propose M, P, A, S, Auto et des programmes sujets (Portrait, Paysage, Macro, Sport, Nuit). La
  visée sert de cellule (mesure pondérée au centre) et l'application règle ouverture, vitesse et ISO selon le mode :
  programme qui ouvre puis accélère, vitesse de sécurité selon la focale, ISO auto plafonné par mode, correction
  d'exposition ±3 IL. A garde l'ouverture choisie, S la vitesse ; Sport passe en AF-C et rafale. En M, la mesure
  devient le posemètre. Le mode choisi est retenu. Si la visée ne montre pas l'exposition (« Effet des réglages »
  coupé), la simulation s'arrête et le journal l'explique.

- **Sony : même interface de prise de vue que les Nikon**. Une fois relié (QR code ou saisie), l'appareil Sony est
  présenté comme un boîtier : visée plein écran, lecture et réglettes de l'exposition, menu rapide, séries, galerie
  (l'aperçu de chaque vue y arrive). Réglages repris : mode, ouverture, vitesse, ISO et ISO auto, correction,
  balance des blancs, mise au point, flash, cadence, batterie — modifiables quand l'appareil le permet. Zoom optique
  par les boutons T et W sur la visée. Banc de tests : le contrôleur Nikon pilote le faux RX10 IV.
  Dernier appareil retenu : **Se reconnecter** d'un appui (mot de passe chiffré), ou **Oublier**. Cadence
  « Continu » désormais acceptée par le RX10 IV ; vues restantes de la carte lues sur l'appareil (une série n'est plus
  bloquée par une carte vue comme pleine).

- **Sony RX10 IV** : visée attendue puis relancée automatiquement (l'appareil ne l'annonce qu'après quelques
  secondes), réglages en lecture seule affichés sans flèches, balance des blancs, flash et entraînement modifiables
  (valeurs lues sur l'appareil), batterie lue dans les deux formats Sony, pose longue terminée par awaitTakePicture.
  Banc de tests : un faux RX10 IV qui reproduit le rapport d'un vrai boîtier (55 API, erreurs, flux de visée).
  Écran Sony lisible (libellés des réglages auparavant noirs sur fond noir) ; batterie et entraînement lus par getEvent 1.2
  (repli en 1.0) ; valeurs permises de la balance des blancs et de l'entraînement demandées dès que l'appareil les annonce.

- **Version publiée : ML Kit réparé** (lecture du QR code Sony, visages, poses, détourage des personnes) : l'optimiseur
  de la version publiée retirait des classes que ML Kit crée lui-même ; l'appli plantait dès l'ouverture du lecteur.

- **Rapport de plantage** : l'écran de secours n'apparaît plus qu'une fois par plantage (il revenait à chaque lancement
  tant qu'on ne touchait pas « Relancer »).

- **Sony : connexion par le QR code de l'appareil**. « Scanner le QR code de l'appareil » lit le code affiché par
  Ctrl avec smartphone (caméra arrière du téléphone, décodage sur place, hors ligne) et rejoint directement son Wi-Fi ;
  la saisie du réseau et du mot de passe reste possible.

- **Choix du boîtier dès le lancement** : en tête de l'écran de connexion, « Nikon | Sony RX10 IV ». Un toucher sur
  Sony ouvre son écran de connexion ; le même sélecteur y ramène au Nikon tant qu'aucun Sony n'est relié.

- **Guide des menus du boîtier** (Réglages de l'appli › Guide des menus du boîtier) : tous les menus du Z6 III
  (firmware 2.00) parcourus comme sur le boîtier (onglets, liste, multi-sélecteur, recherche), chaque réglage expliqué
  pour débutant avec ses valeurs, un exemple concret, un conseil et ce qu'il faut éviter, en français ou en anglais.
  La page est **embarquée** : elle s'ouvre sans Internet, même quand le téléphone est sur le Wi-Fi du boîtier. Une
  **version en ligne** (GitHub Pages) s'ouvre dans le navigateur. Guide non officiel, tiré du manuel Nikon.

- **Essai du boîtier, nouveaux essais (version 2)** : capture haute vitesse+ et pré-déclenchement. Un mode C (C30
  d'abord) est écrit et relu, puis le pré-déclenchement est réglé dans ce mode. Avec photos : en C30, 1 s de tampon et
  1 s après l'appui, l'appli compte les vues d'une commande (la rafale part-elle, les vues d'avant l'appui sont-elles
  là ?), puis essaie AfDrive en guise de **demi-appui** et recompte. Toutes ces vues sont effacées de la carte, tous les
  réglages rétablis.
- **Essais reproposés après une mise à jour** : chaque essai garde la version de la batterie d'essais. Quand l'appli
  apporte des essais nouveaux ou modifiés, la connexion suivante propose de refaire **tout** l'essai, en nommant les
  nouveautés, même si l'on avait choisi « Ne plus proposer » (qui ne vaut que jusqu'à la version suivante).

- **Loupe de mise au point, à tout moment** : écarter deux doigts sur la visée agrandit autour du point AF, cran par
  cran (25, 50, 100, 200 %) ; deux touchers : 100 % à l'endroit touché. Zoom **du boîtier** (vrais pixels du capteur) ;
  à défaut, l'appli agrandit sa visée (« téléphone »). Un doigt déplace la zone agrandie, une **mini-carte** montre où
  l'on est (la toucher : vue entière). Une **bague de mise au point** se pose au bas de l'image : lente = pas fins,
  rapide = grands pas, lancée = élan ; en AF, le boîtier passe en MF le temps de la loupe. Loupe ouverte, les **touches
  de volume** règlent la netteté au lieu de déclencher. Maquette : `docs/maquettes/loupe-mise-au-point.html`.

- **Pinceau-téléphone : le téléphone est la lumière** (nouveau choix par défaut du pinceau lumineux). Bras tendu, écran
  vers l'appareil, on pivote depuis l'épaule : les capteurs d'orientation disent où il pointe dans le cadre (visée
  calibrée en visant le centre, immobile, ou d'un toucher). L'écran **ne s'allume que sur le tracé** : un écart ne
  marque jamais la photo, la pose n'est jamais arrêtée. Guidage **sans regarder** : son continu sur le tracé, **haché**
  en s'écartant (bips d'autant plus lents qu'on est loin), **bips creux** qui se resserrent pour rejoindre le début du
  trait suivant ; la **hauteur** dit le temps : à son rythme, elle monte le long du trait (on entend la fin venir) ;
  en rythme **minuté**, plus aigu = en retard, plus grave = en avance. Vibrations au début et à la fin des traits, en
  sortant du tracé, à la fin. **À mon rythme** : une seule pose B, refermée dès que le dessin est fini. Réglages :
  taille du geste, couleur (dont arc-en-ciel), lumière plein écran, ronde ou fine, son, vibrations, précision.
  **Répétition** : même geste sans déclencher, puis le geste relevé s'affiche sur le dessin avec la part couverte et
  l'écart moyen. L'ancien guide (autre lampe) reste au choix ; les poses enchaînées ne sont plus le choix par défaut.
  Maquette jouable (souris = téléphone, avec le son) : `docs/maquettes/pinceau-telephone.html`.

- **Galerie en deux onglets, Carte SD | Téléphone** : la carte du boîtier d'un côté, ce que l'application a rangé sur
  le téléphone (Images › ZRemote) de l'autre. Onglet Carte : **filtres** Tout / JPEG / RAW (NEF) / Vidéo avec leur
  nombre ; une **pastille bleue** sur les photos déjà copiées sur le téléphone ; appui long pour choisir, puis
  **Rapatrier** (JPEG et NEF). Onglet Téléphone : les **créations** (fusion, HDR, ND, double exposition, pinceau
  lumineux) en bandeau, puis les copies et versions au look par jour, avec **« SD »** sur ce qui est aussi sur la carte
  (sans « SD » : uniquement sur le téléphone) ; visionneuse plein écran (NEF compris, par leur aperçu), effacement du
  téléphone seulement. L'anneau animé d'un calcul en cours s'affiche sur l'onglet Téléphone.
- **NEF** : la visionneuse zoome dans un NEF comme dans un JPEG (le JPEG pleine définition qu'il contient).
- **Vignettes grises corrigées** : après un pinceau lumineux à essais ou une double exposition, des vues effacées de la
  carte (essais ratés) ou annoncées sous un numéro provisoire restaient en galerie, grises, jusqu'au redémarrage. Elles
  en sortent désormais (effacement, ou absence de la carte 20 s après l'annonce). Une vignette illisible montre son nom
  et son type au lieu d'une case grise.
- **Calculs en pleine définition** : fusion, HDR, ND, double exposition et pinceau lumineux enchaîné sont calculés à la
  définition du boîtier (24 Mpx sur Z6 III ; JPEG qualité 97), plus petit seulement si la mémoire manque. Un NEF sans
  JPEG est fusionné à partir de son JPEG pleine définition intégré (avant : l'aperçu, réduit).

- **Calculs en cours visibles, fin annoncée** : pendant une fusion sur le téléphone (empilement, HDR, ND, double
  exposition, pinceau lumineux), un **anneau animé** tourne sur la vignette de la dernière prise (visée) ; dans la
  galerie, une pastille animée « … en cours · 3 / 12 » en haut, et la création à venir en tête du bandeau « Créations du
  téléphone ». À la fin, une **fenêtre** montre l'image obtenue et où elle est enregistrée : **Voir** ouvre la galerie
  sur elle ; en cas d'échec, la raison.
- **Galerie revue** : rangée par **date de prise**, la plus récente **tout en haut**, avec une séparation par jour
  (« Aujourd’hui », « Hier », puis la date). Les numéros d'objet du boîtier ne suivent pas l'ordre de prise (et ceux
  au-delà de 0x7FFFFFFF passaient en fin de liste) : les dates de tous les fichiers sont lues en tâche de fond, avec
  l'avancement affiché. La **photo qu'on vient de prendre** est toujours en tête, même si le boîtier ne la liste pas
  encore. Les **dossiers** de la carte ne sont plus montrés comme des vignettes vides. Une carte qui répond « occupé »
  est relue jusqu'à trois fois, sinon sa dernière liste est gardée (ses photos ne disparaissent plus). Nouvelle
  connexion : la liste est relue. **Créations du téléphone** (fusion, HDR, ND, double exposition, pinceau lumineux)
  en bandeau en tête : un toucher ouvre la photo avec sa version, ou l'image seule si sa photo n'est pas sur la carte.
  Maquette : `docs/maquettes/galerie.html`.
- **Pinceau lumineux enchaîné corrigé** : la pose en direct part du **grand aperçu** de chaque vue, recadré au format de
  la photo (la petite vignette, en 4:3 avec bandes noires, décalait et écrasait le tracé). Les bouts de chaque traînée
  sont repérés **le long du dessin** (un geste courbe gardait de faux bouts) ; un reflet loin du tracé ne compte plus.
  Pas de raccord si les bouts sont loin du dessin. Vues rangées par numéro de fichier. Le suivi n'arrête la série
  qu'après trois vues de suite hors du motif. Fusion annoncée : galerie (Créations du téléphone) et Images › ZRemote.
- **Pinceau lumineux en poses enchaînées** (choix par défaut, « Prise de vue ») : au lieu d'une seule pose B, des vues
  de **1/4, 1/2 ou 1 s** prises à la suite (vue de fond pendant le compte à rebours, lumière éteinte). Chaque vue
  s'affiche sur le téléphone dès qu'elle arrive (vignette du boîtier) : la traînée réelle se construit sous le dessin,
  sans caméra frontale. Les **temps morts** entre deux vues sont comblés : la traînée de chaque vue est repérée (bouts,
  couleur, épaisseur), et un **pont** suit la courbe du dessin entre la fin d'une vue et le début de la suivante, décalé
  pour coller aux bouts réels (courbe d'Hermite sans dessin) ; pas de pont si la lumière devait être éteinte ou si les
  bouts sont trop loin. À la fin, **fusion sur le téléphone** en pleine définition (« éclaircir », fond d'une seule vue),
  enregistrée dans la galerie (version « Pinceau lumineux » de la série, regroupée sous la première vue) ; les vues
  restent sur la carte. Le **suivi** compare la traînée de chaque vue au dessin sur son temps : avec « Recommencer », un
  écart (deux vues de suite) ou la lumière perdue arrête la série, efface ses vues, et le tracé reprend.
- **Déclenchement intelligent sur les personnes** (tuile « Déclench. auto », choix **Visage** et **Geste**) : la visée
  est analysée sur le téléphone (ML Kit, modèles embarqués : hors ligne, sans services Google).
  **Visage** : attendre le **sourire**, les **yeux ouverts** ou les deux, de **tous** les visages (photo de groupe sans
  yeux fermés) ou d'**au moins un** ; des **lunettes noires** comptent comme des yeux ouverts (verres repérés : nettement
  plus sombres que la peau, sans le blanc de l'œil) ; un passant au loin (visage bien plus petit) est ignoré ; la
  condition doit tenir un instant (0,1 à 0,5 s selon la sensibilité) pour écarter un clignement. **Geste** : de loin
  (5 m environ, pose du corps) **main levée**, **deux mains** levées, **mains jointes** ; de plus près (2 à 3 m, doigts
  repérés par MediaPipe sur le GPU, dans un recadrage autour des poignets) **V de victoire**, **OK** (pouce et index en
  rond), **cœur** des deux mains. Puis un **compte à rebours** réglable (0 à 10 s) pour reprendre la pose. Sensibilité,
  pause et nombre de vues comme les autres déclencheurs. Le modèle des mains (≈ 7,8 Mo) est téléchargé à la compilation
  et vérifié par son empreinte, pas versé dans le dépôt.
- **Pinceau lumineux synchronisé** (tuile « Pinceau lumineux ») : la figure se trace du doigt sur la visée figée (ou un
  modèle : cœur, étoile, spirale) ; rythme **du dessin** ou **régulier**, durée du tracé automatique ou choisie (5 s à
  2 min). **Répéter** joue le guide sans déclencher ; **Lancer la pose** laisse 3 s pour se placer, puis ouvre une pose B
  de la durée du tracé : l'écran, tourné vers le modèle (en **miroir**, luminosité au maximum, fond noir), montre le point
  à suivre, la part déjà tracée, la suite en pointillés, et quand **allumer** ou **éteindre** pour passer au trait suivant,
  avec un bip à chaque changement. Le guide démarre à l'ouverture effective de l'obturateur. Les modes exigés sont
  imposés le temps de la pose : **M**, **vue par vue**, **ISO auto coupé**, vitesse **Bulb** ; tout est rétabli
  ensuite.
- Maquette : `docs/maquettes/pinceau-declencheur.html`.
- **Pinceau lumineux : taille et position de la figure** : boutons **−** / **+** (pas de ×1,25, taille affichée en % du
  cadre), **Plein cadre** (la plus grande taille qui tient, centrée), ou **deux doigts sur le dessin** (pincer pour
  agrandir ou réduire, glisser pour déplacer ; aperçu en direct). La figure reste toujours entière dans le cadre et le
  rythme du dessin est gardé. **Nouveaux modèles** : **infini** (d'un seul trait depuis le croisement), cercle, fleur,
  vague, éclair, sourire (quatre traits, lumière éteinte entre eux).
- **Pinceau lumineux : visée en répétition, réglages de pose, silence** : **Répéter** montre la visée live du boîtier
  (en miroir si choisi) sous le guide, au lieu d'un écran noir. **Lancer la pose** règle le boîtier pour le light
  painting : **M**, **vue par vue**, **ISO fixe** (100, 200, 400 ou 800 ; 100 par défaut), **ouverture** (f/5.6, f/8,
  f/11 ou inchangée ; f/8 par défaut), **sans autofocus** (le noir le faisait échouer), vitesse fixe la plus courte
  couvrant le tracé (jusqu'à 30 s), sinon pose B ; attente de fin de pose adaptée à sa durée ; tout est rétabli ensuite.
  Le passage en M est réessayé si le boîtier répond occupé, et vérifié avant la pose. Le déclencheur vocal ne
  fait plus de bips réguliers (sons du système coupés pendant l'écoute), n'écoute qu'appli au premier plan et se coupe
  pendant le pinceau lumineux.
- **Pinceau lumineux : suivi de la lumière réelle** (section « Suivi de la lumière ») : le téléphone, posé près du boîtier
  écran tourné vers la scène, suit la source lumineuse avec sa caméra frontale (images analysées sur place, rien n'est
  enregistré ; autorisation demandée à la mise en marche). Aucun calibrage : la correspondance entre la vue du téléphone
  et le cadre du boîtier (angle, échelle, décalage, miroir) est recalculée en continu sur le tracé déjà fait. Si la
  lumière s'éloigne trop du motif (tolérance **souple**, **normale** ou **stricte**) ou n'est plus vue pendant un trait,
  l'essai est annulé : pose B refermée aussitôt (vitesse fixe : à son terme), photo ratée **effacée de la carte**, et l'on
  recommence au début (essai n° 2, 3… jusqu'à 10 ; arrêt si la lumière n'est jamais vue). Pendant le guide, un anneau
  orange montre où le téléphone voit la lumière, et « Lumière suivie » / « Calage… » / « Lumière non vue » ; la reprise
  est annoncée pendant le compte à rebours. En répétition, même suivi, sans photo. Les essais ratés ne partent pas vers
  le téléphone (transfert automatique suspendu, repris pour la photo réussie).
- **Galerie : effacer aussi du boîtier** : les photos copiées sur le téléphone puis effacées de sa galerie (ou mises à la
  corbeille) sont repérées à l'ouverture de la galerie du boîtier (même numéro, nom et taille) ; un bandeau propose
  **Effacer du boîtier** (avec confirmation) ou **Garder**. Effacer un empilement (vues de mise au point, HDR…) emporte
  désormais toutes ses vues, et la confirmation les compte.
- **Pinceau lumineux : pose en direct** (section « Caméra du téléphone », active par défaut) : le boîtier n'envoie
  aucune image pendant une pose (capteur occupé, écran éteint) ; la caméra frontale du téléphone la reconstitue en basse
  définition : la lumière s'accumule image après image comme sur le capteur (chaque point garde sa valeur la plus forte,
  en couleurs ; le bruit des images sombres n'est pas cumulé), recalée sur le cadrage du boîtier dès que le tracé le
  permet, sous le dessin modèle. Le suivi s'affiche en même temps (**Lumière suivie**, **Hors du motif**, anneau à la
  position vue), à la tolérance choisie ; il n'annule la pose que si **Recommencer si la lumière s'écarte du motif** est
  coché. L'autorisation de la caméra est demandée au lancement si besoin (refusée : guide seul).
- **Double exposition : partir d'une photo** : la tuile propose **Choisir dans la galerie de l'appli** (galerie du
  boîtier en mode choix : un toucher prend la photo comme première vue), **Choisir une photo du téléphone** (sélecteur
  de photos du système, orientation respectée) ou **Prendre la première vue**. La seconde vue peut être prise avec
  l'appli **ou avec le déclencheur du boîtier** : elle est fusionnée de même (avant, seule une prise par l'appli
  déclenchait la fusion, d'où des doubles expositions jamais créées). Le résultat est enregistré dans la galerie du
  téléphone (Images/ZRemote) et la galerie de l'appli le montre **à la place de la seconde vue** (vignette calculée),
  comme les empilements, HDR et ND.
- **Galerie : photos du boîtier manquantes** : les séries mémorisées (empilement, HDR, ND, double exposition) sont
  vérifiées par le nom de leur première vue ; si la carte a été formatée, changée ou des vues effacées sur le boîtier,
  les numéros repris par de nouvelles photos les masquaient : ces séries périmées sont maintenant oubliées. Les
  informations de fichiers lues au boîtier sont relues à chaque connexion (elles l'étaient d'une session à l'autre) ;
  galerie ouverte, la liste est relue de la carte peu après chaque vue ajoutée ou retirée (le boîtier annonce parfois un
  numéro provisoire) ; un emplacement de carte qui répond occupé est réessayé.
- Maquette : `docs/maquettes/pinceau-declencheur.html` (pose en direct simulée, suivi affiché).
- **Pictogrammes des modes de prise de vue (Outils)** : chaque mode a son icône ambre en tête (retardateur, timelapse,
  jour → nuit, bracketing, pose longue, ND virtuel, double exposition, déclencheur auto — un œil qui guette —, pinceau
  lumineux — trait de lumière et lampe —, empilement — plans de netteté en perspective). Les choix aussi : mouvement,
  éclair, son, visage, geste ; 3 à 9 vues du bracketing (barres du sombre au clair) ; vers l'infini (montagne) ou vers
  le proche (fleur) ; chaque modèle du pinceau lumineux dessiné avec sa propre forme.
- **Curseurs et défilement** (Outils, menu, recettes de looks, double exposition) : l'appui seul ne change plus rien ;
  un glissement d'abord vertical fait défiler sans toucher au réglage ; seul un glissement d'abord horizontal, ou un
  toucher bref, règle la valeur.
- **Double exposition (niveaux Avancé et Pro)** : la première vue (prise depuis la tuile « Double expo », ou n'importe
  quelle photo de la galerie via le bouton ◎◎) est fusionnée **en direct** avec la visée : ce que l'on voit est déjà le
  résultat. Elle se place au doigt (glisser, pincer, tourner). Le mode **Auto** analyse la première vue et explique son
  choix : sujet sombre sur fond clair → **silhouette** remplie par la seconde vue (seuil d'Otsu, bord fondu, réglable),
  sujet clair sur fond noir → silhouette inversée, image sombre → écran, claire → produit, sinon éclaircir. Modes manuels :
  écran, éclaircir, moyenne, produit, silhouette ; opacité ; réinitialiser. Le déclencheur prend la seconde vue, la fusion
  est refaite en pleine définition (≈ 6 Mpx) et la galerie montre la double exposition avec ses deux vues.
- **HDR sur le téléphone** : le bracketing (3 à 9 vues) est suivi d'une fusion d'exposition (pondérations bonne
  exposition × contraste × saturation, vues alignées malgré leurs expositions différentes) : ombres et hautes lumières
  gardées, rendu naturel. Option « Fusion HDR » dans la tuile Bracketing.
- **Filtre ND virtuel** (tuile « ND virtuel », 4 à 64 vues) : série prise à la suite puis moyennée sur le téléphone, bougé
  compensé : eau et nuages lissés, passants effacés, sans filtre.
- **Galerie** : empilement, HDR, ND et double exposition sont chacun une seule photo (« HDR · 3 vues · résultat »,
  rangée « Vues de la série » pour voir chaque vue).
- **Déclencheur automatique** (tuile « Déclench. auto ») : **mouvement** dans le cadre (exposition automatique ignorée),
  **éclair** (saut de luminosité ; le délai Wi-Fi de 0,2–0,5 s attrape les éclairs à plusieurs arcs), **son** (micro du
  téléphone, au-dessus du bruit ambiant). Sensibilité 1–5, pause après chaque vue, nombre de vues ; le niveau mesuré
  s'affiche en direct ; « Arrêter » termine proprement.
- **Timelapse jour → nuit** (option « Jour → nuit » du timelapse, mode M) : après chaque vue, la vignette est mesurée et
  l'exposition corrigée d'au plus ⅓ IL (pose allongée jusqu'à l'intervalle − 1,5 s, puis ISO jusqu'à 6400 ; l'inverse au
  lever du jour), en gardant un peu d'assombrissement. Réglages d'origine rétablis à la fin.
- **Calendrier du soleil et de la lune** (position du téléphone) : heure dorée, coucher, heure bleue, lever, phase de la
  lune dans la tuile Timelapse ; départ programmable à l'heure dorée, au coucher, à l'heure bleue ou à l'aube.
- **Géolocalisation des photos** (Outils, désactivée par défaut) : la position du téléphone est inscrite dans l'EXIF GPS
  des JPEG enregistrés sur le téléphone (transferts, looks, fusions) qui n'en ont pas déjà ; RAW intacts.
- **Empilement = une seule photo dans la galerie** : la grille ne montre que sa première vue, avec la pastille « 15 vues » ;
  la visionneuse affiche la fusion, et une rangée « Vues de l'empilement » (Fusion, 1, 2, 3…) permet de voir chaque
  vue intermédiaire (aperçu, zone AF, pleine définition au zoom, rapatriement ou suppression de la vue montrée).
  Les empilements sont mémorisés d'une ouverture de l'appli à l'autre.
- **Empilement : la mise au point bougeait bien… puis l'AF la remettait** : les valeurs « avec / sans AF » du
  déclenchement Nikon (0x9207) étaient inversées (vérifié dans libgphoto2 : 0xFFFFFFFE = AF avant la vue,
  0xFFFFFFFF = sans AF). Chaque vue de l'empilement refaisait donc le point au même endroit ; et le déclencheur de
  l'appli, censé faire l'AF, ne le faisait pas. Corrigé partout (vues, pose B).
- **Fusion de l'empilement sur le téléphone** : à la fin, les vues (JPEG ; aperçu pour un RAW seul) sont rapatriées,
  alignées (respiration de l'objectif et léger décalage compensés) et fusionnées en une image nette partout (≈ 6 Mpx),
  enregistrée dans Photos › ZRemote et montrée dans la galerie comme version « Fusion » de la première vue.
- **Obturateur silencieux (Z6 III)** : après une vue, le boîtier répond « déclenchement silencieux en cours » (0xA201)
  au lieu de « occupé » ; c'était pris pour une erreur (empilement arrêté après 0 vue alors que la photo était prise).
  Ces réponses (0xA200–0xA202) sont désormais attendues comme un simple « occupé », partout (vues, visée, séquences).
  Le toucher relance aussi la visée si elle s'est coupée (0xA00B).
- **Suivi 3D et suivi du sujet à distance** : le boîtier ne suit un sujet que tant que l'AF est maintenu (AF-ON), ce que
  la télécommande ne peut pas faire ; le toucher ne faisait donc qu'une mise au point. Désormais, en AF-C, l'appli suit
  le sujet touché sur la visée (coins ambrés) et y replace le collimateur en relançant l'AF jusqu'à 4 fois par seconde.
  Toucher le sujet arrête le suivi, toucher ailleurs le relance ; « Sujet perdu » au bout de 1,5 s sans le retrouver.
- **Empilement de mises au point réparé** : il s'arrêtait après la première vue, puis (en AF-S avec priorité à la mise
  au point) avant même la première (0xA002, déclenchement refusé faute de point). Il s'adapte désormais aux réglages du
  boîtier : priorités AF-S / AF-C passées sur « déclenchement » (puis MF pour les vues si besoin) quand une vue est
  refusée, AF-S pour le déplacement quand l'asservissement le refuse, visée relancée et refus passagers réessayés.
  Tous les réglages touchés sont rétablis à la fin. En cas d'arrêt, le message indique la vue et la raison, et le
  diagnostic détaille chaque étape.
- **Pipette de la couleur partielle dans la galerie et en relecture** : avec un look à couleur partielle en cours de
  choix, toucher la photo prend la couleur à garder (moyenne de 5 × 5 pixels, zoom et rotation pris en compte) ;
  « Couleur gardée » ou « Couleur trop neutre » s'affiche un instant. Ailleurs, le toucher garde son rôle habituel.
- **Looks réglables après la prise, en relecture comme dans la galerie** : bouton « Ajuster » sous la rangée de looks —
  intensité et recette complète (couleur, couleur partielle, teintes, tonalité, virage, matière, optique et fuites de
  lumière, cadre), aperçu en direct ; l'enregistrement rend la photo en pleine définition avec ces réglages, sans
  toucher au look de la visée ; « Revenir à l'origine » et « Enregistrer comme nouveau look ».
- **Pleine définition au zoom dans la visionneuse** : au-delà de ×1,3, la zone visible est décodée depuis le fichier
  complet (JPEG de la carte rapatrié une fois en cache, 8 derniers gardés ; versions au look depuis le téléphone), à la
  définition de l'écran, après chaque geste ; pastille « HD » pendant le chargement. Avant, l'aperçu du boîtier (~1–2 Mpx)
  ou la version à 2048 px étaient simplement agrandis. Un look ajouté réutilise le JPEG déjà rapatrié.
- **Appairage Wi-Fi une fois pour toutes** : GUID de l'hôte tiré de l'identifiant Android de l'appli quand aucun n'est
  retenu (stable même après réinstallation ou effacement des données ; le GUID déjà appairé est gardé) ; à l'ouverture
  de l'appli, connexion automatique si le téléphone est déjà sur le Wi-Fi du boîtier retenu.
- **Galerie : versions au look visibles** : la vignette d'une version restait noire et la visionneuse montrait
  l'original — la lecture des dimensions (`inJustDecodeBounds`, qui rend toujours null) était prise pour un échec.
- **Recherche des réseaux Wi-Fi** : si elle ne trouve rien sous Android 13+, la localisation est demandée (certains
  constructeurs l'exigent malgré « Appareils à proximité ») puis la recherche est relancée.
- **Wi-Fi du boîtier rejoint dans les réglages du téléphone** (certains téléphones, dont Honor sous Android 15, ne
  rejoignent pas le boîtier sur demande de l'appli) : un réseau Wi-Fi déjà rejoint dans le sous-réseau du boîtier et sans
  Internet est utilisé tel quel ; à défaut la demande à Android est limitée à 20 s, puis le panneau Wi-Fi s'ouvre (clé
  copiée) et l'appli reprend dès que le téléphone est sur le réseau. Après l'appairage, l'appli attend que le téléphone
  revienne seul sur le réseau enregistré. Veille : une recherche Wi-Fi vide ne fait plus croire le boîtier hors de portée.
- **Reconnexion après appairage, d'après le journal du Z6 III** : le boîtier refuse les connexions ~20 s puis coupe son
  Wi-Fi (ENONET) ; l'appli redemande alors le réseau à Android et réessaie jusqu'à 2 min au lieu d'abandonner. Recherche
  mDNS limitée au premier essai (rien n'est annoncé en connexion directe). Recherche des réseaux : cause affichée quand
  elle ne donne rien (localisation coupée, permission, Wi-Fi coupé).
- **Diagnostic Wi-Fi** : journal daté de chaque étape (réseau obtenu, adresses, annonces mDNS du boîtier, essais PTP/IP,
  étapes de l'appairage), affiché sous l'échec et partageable ; bouton « Refaire l'appairage ». Le boîtier est cherché en
  mDNS (`_ptp._tcp`) : adresse réelle et état d'appairage annoncé (`apps=PAIR` / `$DSC`) pris en compte ; en mode routeur,
  l'adresse IP peut rester vide. Connexion refusée ou sans route réessayée 20 s (90 s après l'appairage, le temps que le
  boîtier redémarre son Wi-Fi), réseau du boîtier redemandé s'il a été perdu.
- **Appairage Wi-Fi automatique des Z récents** (Z6 III, d'après libgphoto2 et NikonLink) : à la première connexion
  d'un profil, l'appli ouvre la session, lit le code d'appairage (0x952B, mode appairage 0x9439/9 en secours), l'affiche
  en grand pour comparaison, renvoie l'accord (0x935A), détecte la validation sur le boîtier (DeviceInfoChanged), puis
  ferme sans CloseSession et se reconnecte seule avec le même GUID. Appairage retenu par réseau ; refus « profil appairé
  ailleurs » (InitFail 1) expliqué et appairage oublié. Guide : « Connexion à l'ordinateur » (pas SnapBridge ni ML-L7),
  aide enrichie (une seule appli à la fois). Simulateur et tests.
- **Zones AF et modes AF des hybrides Z** (codes relevés dans libgphoto2) : la zone AF passe aussi par la propriété
  standard FocusMeteringMode (0x501C) et, sur 0xD05D (StillFocusMeteringMode des Z) comme sur 0xD061 (StillFocusMode),
  la table se choisit sur les valeurs du boîtier — valeurs Z 0x80xx (précision, point sélectif, dynamique, zone large
  S/L/C1/C2, suivi 3D, auto ; AF-S, AF-C, AF-F, MF) ou valeurs des reflex. Les scènes prennent le premier code qui propose
  la zone voulue. Codes des Z récents (mode silencieux 0x1D011, type d'obturateur, zones C1/C2…) relevés dans le rapport.
- **Plus rien hors d'atteinte dans le menu rapide** : sous le niveau Pro, chaque page (AF, exposition, image) finit par
  une tuile « Plus de réglages » qui passe au niveau suivant — zone AF (suivi 3D…), détection du sujet, MF et réglages
  du boîtier en Avancé ; réglages fins de l'AF en Pro.
- **Rapport du boîtier enrichi** : valeurs autorisées de chaque réglage lu, réglages refusés avec leur code, réponse
  brute de GetVendorCodes — pour caler les correspondances Z6 III restantes.
- **Tous les réglages du Z6 III accessibles** : le boîtier ne liste plus ses réglages Nikon par GetVendorPropCodes
  (0x90CA, absent) mais par GetVendorCodes (0x9439), désormais lu ; surtout, chaque réglage connu de l'application est
  essayé directement, annoncé ou non. Vitesse, ISO auto, zones AF, Picture Control… réapparaissent, en M comme ailleurs.
- **Conseils d'exposition de photographe** : le levier dépend du mode, selon le triangle d'exposition enseigné en école.
  En P, A, S (ou M avec ISO auto), la mesure est trompée : correction d'exposition (2/3 IL). En M : trop clair → retour
  vers l'ISO de base, puis vitesse plus rapide, puis fermer (jusqu'à f/11, diffraction) ; trop sombre → vitesse plus lente
  tant qu'elle reste sûre à main levée (1/60 s), puis ISO jusqu'à 3200, puis ouvrir, puis ISO au-delà. Sans écrêtage, en
  A ou P sans ISO auto : vitesse sous 1/60 s → monter l'ISO (bougé) ; ISO ≥ 1600 à plus de 1/1000 s → le baisser (bruit).
  Chaque conseil s'applique d'un geste avec la valeur exacte.
- **Toucher pour mettre au point corrigé** (USB et Wi-Fi) : le point touché est traduit dans le repère de l'image entière
  donné par l'en-tête de visée (6048×4032 sur Z6 III), loupe comprise, et non plus dans celui du petit JPEG de visée,
  qui envoyait le collimateur dans le coin supérieur gauche. L'en-tête des hybrides Z, décalé de 8 octets (taille de
  l'en-tête et des données en tête), est reconnu — relevé sur Z6 III firmware 2.00 grâce au rapport du boîtier (H28
  confirmée). Le cadre AF affiché suit la même lecture. Un refus du déplacement du collimateur (zone AF automatique)
  n'empêche plus l'autofocus.
- **Rapport du boîtier** dans le diagnostic partagé : opérations reconnues, priorité obtenue, réglages restés en lecture
  seule, repère et en-tête de visée, résultat du dernier toucher — de quoi corriger à distance ce qui coince sur le boîtier.
- **Priorité des commandes au téléphone** (USB et Wi-Fi) : à la connexion, l'application demande au boîtier de lui
  céder la main (opération Nikon ChangeCameraMode, comme les logiciels de pilotage sur ordinateur) ; les réglages qu'il
  gardait en lecture seule deviennent modifiables depuis le téléphone. Il la reprend à la déconnexion. Outils › Priorité
  des commandes : Téléphone (par défaut) ou Boîtier. Si le boîtier refuse, un message le dit. Le mode d'exposition
  (P, S, A, M) peut rester fixé par la molette. Hypothèse H27, à confirmer sur Z6 III.
- **Versions d'une photo** : avec « Look + original », les deux sont associées dans la galerie (pastille ambrée sur la
  vignette, nombre de versions). Dans la visionneuse, une rangée « Original · versions » sous la photo : un toucher passe
  de l'une à l'autre, le choix suit d'une photo à l'autre, maintenir le doigt sur une version montre l'original. La
  corbeille efface la version montrée (téléphone seulement), le téléchargement ne vise que l'original.
- **Ajouter un look après coup** : « + Look » dans la visionneuse, choix parmi les vignettes avec aperçu immédiat sur la
  photo, puis rendu en pleine définition depuis l'original de la carte ; un look déjà enregistré est remplacé.
- **Galerie ouverte pendant la prise** : la nouvelle vue y paraît aussitôt, en tête.
- **Outils uniformisés** : bracketing, timelapse, pose longue et empilement se règlent et se lancent dans le menu
  rapide même (choix, crans, bouton de départ ambre), sans page à part. La page Outils reprend les mêmes cellules
  (séquences, scènes, niveau d'interface, préréglages, studio, transfert, diagnostic) : plus de formulaires de l'ancien style.
- **Bracketing à tous les niveaux** (Simple compris), **empilement de mises au point dès le mode Avancé**, en tuiles
  du menu rapide (plus réglage fin caché).
- **Partout le même style** : recette des looks (curseurs en cellules « Nom · valeur »), confirmations (suppression,
  déconnexion, câble USB), barre de sélection et transferts de la galerie, écran de connexion (boutons, champs, mode
  routeur), pastille de séquence.
- **Flou corrigé** : « Flou artistique » diffuse vraiment l'image (mélange avec sa version floue, au lieu d'un simple
  contraste local) ; le flou de « Miniature » est près de trois fois plus fort. GPU et CPU identiques.
- **Galerie** : pincer la grille agrandit ou réduit les vignettes (1 à 8 par rangée ; aussi par actions d'accessibilité).
- **Visionneuse plein écran** : toucher une photo l'ouvre ; glisser passe à la voisine, pincer agrandit jusqu'à ×8 et
  déplace, double appui ×1 ↔ ×2,5. Comme en visée, DISP fait passer les informations de image seule → essentielles
  (mode, vitesse, ouverture, ISO, correction) → complètes (focale, objectif, mesure, flash, fichier, histogramme) ;
  AF superpose la zone de mise au point enregistrée par le boîtier. Photos en portrait redressées (orientation EXIF).
  - EXIF lu en tête du fichier (256 Ko au plus, GetPartialObject), JPEG comme NEF ; zone AF tirée du MakerNote
    Nikon (AFInfo2, hypothèse H26 à confirmer sur Z6 III). Le simulateur écrit le même EXIF.
- **Looks : 34 rendus** au lieu de 14 : vingt nouveaux, inspirés des simulations de film décrites dans
  `docs/recherche/fujifilm-looks.md` (noms et réglages propres) : Négatif neutre, Négatif portrait, Négatif grand
  public, Nostalgie couleur, Réaliste, Diapo douce, Diapo intense, Ciné neutre, N&B portrait, Périmé vert / rouge /
  neutre, Lueur douce, Flou artistique, Couleur partielle, Miniature, Pop, Clair lumineux, Sombre dramatique, Ton dynamique.
  - Nouveaux réglages : **couleur par teinte** (8 plages : teinte, saturation, luminosité), densité des couleurs et
    des bleus, retenue des couleurs vives, clarté, lueur (et son seuil), voile de pellicule périmée (teinté), grain
    dans les ombres, flou miniature (et position de la bande nette), **couleur partielle** (couleur gardée, tolérance).
  - **Couleur partielle** : toucher l'image choisit la couleur gardée (moyenne de 5 × 5 pixels ; une zone grise est
    refusée), retenue d'une séance à l'autre.
  - **Recette adaptée au look** : les réglages qui font le look viennent en premier (couleur gardée pour la couleur
    partielle, flou pour la miniature, virage pour le sépia, voile pour le périmé…) ; la couleur par teinte est
    masquée pour le noir et blanc.
- **Looks calculés sur le GPU** (OpenGL ES 3.0) : visée, vignettes, relecture et pleine définition (par bandes de
  512 lignes). La partie couleur est une LUT 3D en texture, les flous (miniature, clarté, lueur, halo) sont lus dans
  les mipmaps de l'image. Le calcul CPU reste le secours (GPU absent, image trop grande) et la référence des tests.
- **Aides de visée sur le GPU** : chaque image de visée n'est copiée qu'une fois vers le GPU. Les fausses couleurs et
  la LUT .cube (jusqu'à 129³) s'affichent désormais en **pleine définition de visée** (avant : 320 px). Focus
  peaking, zébras et image de l'histogramme sont calculés sur le GPU en 320 px, avec les mêmes seuils qu'avant.
- **Visée dessinée directement par le GPU** (TextureView) à la taille de l'écran, téléphone ou tablette : plus de
  relecture de l'image ni de copie vers l'interface à chaque image. Rideau avant · après, appui long (original) et
  cadre instantané sont calculés dans le shader ; seule une version de 320 px est relue (verre dépoli, histogramme,
  aides). Sans GPU, l'affichage par images reste en secours.

# ZRemote 0.15.0

- **Troisième niveau de réglage** dans le menu rapide : quand une valeur demande à être précisée, ses sous-réglages
  apparaissent sous les choix, sur des échelles fines à crans (toucher ou glisser, vibration à chaque cran, envoi au
  lâcher). **ISO auto** en marche : sa **plage**, du minimum (sensibilité de base) au maximum (plafond), deux bornes sur
  une même échelle qui ne se croisent pas, et sa **vitesse minimale** (jusqu'à « Auto », selon la focale) ; la tuile
  affiche la plage (100–6400). **Flash** en service : la correction de l'éclair (en tiers d'IL). **Balance des blancs
  Kelvin** : la température. Un sous-réglage n'apparaît que si le boîtier l'annonce (codes libgphoto2, hypothèse H25 à
  valider sur Z6 III). Lecteurs d'écran : cran suivant / précédent pour chaque borne.
- **Looks** (bouton LOOK) : quatorze rendus façon pellicule (Chrome doux, Diapo vive, Argentique 400, Toy cam,
  Croisé, Ciné sarcelle, Instantané, N&B grain, N&B doux, Sépia, Infrarouge, Sans blanchiment, Rétro 70), **appliqués
  en direct à la visée** par le téléphone. Carrousel dont chaque vignette montre la visée avec le look, intensité de
  0 à 100 %, **avant · après** en rideau à faire glisser, appui long sur l'image pour revoir l'original.
  - **Double enregistrement** : l'original reste sur la carte ; le téléphone rapatrie le JPEG, le rend au look en
    pleine définition (EXIF recopié) et l'enregistre dans l'album ZRemote, avec l'original ou seul. RAW seul : rendu
    depuis l'aperçu du NEF.
  - **Recette** : température, teinte, saturation, noir et blanc, contraste, noirs délavés, hautes lumières douces,
    virage des ombres et des hautes lumières, grain, halo, vignettage, **dix fuites de lumière** (miroirs, variante
    tirée au sort), cadre instantané ou bord de film ; « Enregistrer comme nouveau » crée un look personnel, retenu
    d'une séance à l'autre.
  - **Relecture** : changer de look après coup et enregistrer cette version.
  - **Ambiance d'une photo** (fin du carrousel) : choisir une image du téléphone ; ses couleurs et son contraste
    deviennent un look « Ambiance n », appliqué à la visée et aux photos comme les autres, retenu d'une séance à l'autre.

- **Écran de prise de vue unique** : l'image d'abord, immobile et de taille constante ; fond noir neutre, commandes
  en texte et en voiles translucides.
- **La roue de réglages, le panneau à paliers et la molette fantôme sont retirés.** À leur place :
  - toucher une valeur de la lecture (mode, ouverture, vitesse, ISO, correction), à tous les niveaux d'interface, ouvre
    sa **réglette** : une piste continue de toutes les valeurs qui glisse sous un repère central ; on la fait glisser,
    ou on touche une valeur. Posée sur l'image, elle se referme seule après 3 s. En bout de lecture, l'échelle du
    **posemètre** (±3 IL) ;
  - **menu rapide** en tuiles illustrées, sur cinq pages (favoris, mise au point, exposition, image, aides) : un toucher
    déplie les choix, un second passe à la valeur suivante, un appui long épingle la tuile dans les **favoris, retenus
    d'une séance à l'autre**. Quand l'image laisse une zone noire
    (téléphone en portrait et image en paysage, ou l'inverse), le menu s'y installe à demeure ; sinon le bouton **i**
    le pose en voile au bas de l'image ;
  - **DISP** : image seule, standard, complet (grille des tiers et histogramme) ;
  - après 3 s sans toucher, les inscriptions posées sur l'image s'atténuent.
- Déclencheur : rafale et retardateur se choisissent dans le menu (Déclenchement) et se lisent sur le bouton ; les
  glissements du déclencheur sont retirés. L'appui maintenu reste la mi-course (mise au point).
- Outils (séquences, préréglages, transfert, diagnostic, niveau d'interface) : une page entière, ouverte depuis le menu.
- **Réglages du boîtier en tuiles** (niveau Avancé) : mesure, ISO auto, D-Lighting, flash, qualité, Picture Control,
  zone d'image, stabilisation, silencieux, FOCUS zoom ; au niveau Pro, les réglages fins de l'autofocus (priorités
  AF-C et AF-S, activation AF, Lock-on, AF faible lumière, illuminateur, vitesse et suivi AF vidéo). Une tuile
  n'apparaît que si le boîtier annonce le réglage. **Codes et valeurs repris des reflex Nikon récents, non encore
  vérifiés sur Z6 III** : une valeur inconnue s'affiche par son numéro.
- **Réglages de l'application** : grille (tiers, 4 × 4, diagonales), toucher de l'image (mise au point, mise au point
  + photo, arrêt), **déclenchement à la voix** (« photo ») avec un mode selfie : 3 bips et 3 vibrations, puis la vue.
  La voix demande l'autorisation du micro et la reconnaissance vocale du téléphone.

# ZRemote 0.14.0

- **Roue de bord**, la moins envahissante possible : seul un arc dépasse, au-dessus des commandes (portrait) ou
  contre le rail (paysage). Plus de voile ni de couronne sur l'image, qui reste entière et utilisable (mise au point,
  molette fantôme) roue ouverte.
- **On la tourne au doigt** : glisser le long de l'arc fait défiler les réglages sous le repère ambre, cran par cran
  (vibration), avec élan, butées élastiques et retour magnétique sur un cran. Le moyeu, sous le repère, nomme
  l'élément choisi ; le toucher l'ouvre. Toucher un élément de l'arc y amène la roue, puis l'ouvre.
- Bague d'un réglage : tourner change la valeur, envoyée quand la roue s'arrête. Retour par le bouton du moyeu ; la
  roue retrouve l'élément d'où l'on vient.
- **Tout est animé** : la roue sort de son bord en tournant, chaque couronne s'ouvre en grandissant depuis le centre
  de la roue, le moyeu fait défiler son texte avec elle ; bouton Roue (pastille et icône qui pivote), valeurs de la
  lecture qui glissent en place à chaque changement.
- Lecteurs d'écran : actions « Élément suivant / précédent » (ou cran suivant / précédent) sur le moyeu.

# ZRemote 0.13.0

- **Roue de réglages** (bouton au pouce, appui long sur l'image, ou toucher d'une valeur de la lecture) : tous les
  réglages courants en couronne autour d'un centre transparent, l'image reste visible (sous elle en portrait, à
  côté en paysage). Scènes, mode, ouverture, vitesse, ISO, correction, balance des blancs, AF (mode, zone, sujet,
  AF-ON), aides visuelles, prise de vue (retardateur, rafale, Photo · Vidéo en Pro), « Plus » pour le panneau
  complet. Chaque réglage s'ouvre en bague : tourner le doigt le long de la roue fait défiler les valeurs, cran par
  cran (vibration), envoi au lâcher ; toucher une valeur la choisit. Le déclencheur reste utilisable roue ouverte.
- Lecture de l'exposition discrète (texte, sans pastille), sous l'image ; la pastille, la réglette et la bascule
  Photo · Vidéo de la 0.12 laissent la place à la roue.
- Scènes (Auto, Portrait, Paysage…) de retour à tous les niveaux : dans la roue, et dans les outils en Avancé et Pro
  (elles n'étaient proposées qu'en Simple).
- Correctif : glisser l'image (molette fantôme, panneau) déplaçait aussi le point AF. La mise au point ne part plus
  que d'un appui bref et immobile ; un appui sur un bouton posé sur l'image ne la déclenche plus.

# ZRemote 0.12.0

Plein écran repensé pour agir vite sans quitter l'image :
- **Molette fantôme** : glisser l'image de côté règle le paramètre choisi, cran par cran (vibration), valeur en
  grand au centre pendant le geste, envoyée au lâcher ; en Simple, la correction d'exposition.
- **Pastille d'exposition à cases** (mode, ouverture, vitesse, ISO, correction) : toucher une case la confie à la
  molette fantôme et ouvre une réglette compacte juste au-dessus, refermée seule après 3 s.
- **Déclencheur expert** : appui maintenu = mi-course (mise au point), déclenchement au relâcher ; glisser vers le
  haut = rafale jusqu'à l'arrêt (200 vues au plus) ; vers la gauche = retardateur 10 s ; gestes affichés pendant
  l'appui. Pendant une séquence, il l'arrête ; pastille de séquence sur l'image.
- **Dernière photo** à côté du déclencheur : relecture plein écran de l'aperçu grand format du boîtier, pincer pour
  agrandir (×4), double appui, glisser vers le bas pour revenir.
- **Photo · Vidéo** (Pro) : en vidéo, le déclencheur lance et arrête l'enregistrement.
- Commandes fixes : déclencheur, dernière photo et mode ne bougent plus quand le panneau s'ouvre (bande basse en
  portrait, rail droit en paysage) ; en portrait l'image reste en haut, immobile.
- Le niveau d'interface passe en fin de palier Expert : les onglets du panneau indiquent la profondeur, le niveau
  filtre le contenu. Rappel « Tournez le téléphone » une fois par lancement, 3 s.

# ZRemote 0.11.1

- Correctif : plantage à la fermeture vive du panneau de réglages en plein écran (le ressort de l'animation
  rendait la hauteur du panneau négative).

# ZRemote 0.11.0

- Visée plein écran (bouton aux quatre coins sur l'image ; choix retenu) : l'image bord à bord, barres système
  masquées, et seulement l'état, la batterie, la lecture de l'exposition et le déclencheur au pouce.
- Réglages tirés du bas (glisser vers le haut sur l'image ou la lecture d'exposition, ou appui), en trois paliers :
  - **Essentiel** : groupe d'exposition et molette (scènes en mode Simple) ; l'image remonte au-dessus du panneau
    et reste entière ;
  - **Plus** : aides visuelles, mise au point détaillée ;
  - **Expert** : galerie, niveau d'interface, pause, sortie, puis tous les outils (retardateur, timelapse,
    bracketing, pose longue, presets, outils Pro).
  Onglets pour sauter d'un palier à l'autre, retour arrière pour refermer. En paysage, panneau sur le côté droit,
  l'image se range à gauche ; en portrait, rappel bref « Tournez le téléphone ».

# ZRemote 0.10.0

- Connexion Wi-Fi refaite sur le modèle de l'appli Nikon (SnapBridge) :
  - assistant en trois écrans avec progression : préparer le boîtier (chemins de menus en pastilles, aperçu de
    l'écran du boîtier à laisser affiché), choisir son réseau (recherche lancée d'office, boîtier choisi
    automatiquement s'il est seul), saisir sa clé ;
  - boîtier retenu : carte « Votre boîtier » et reconnexion d'un appui, clé mémorisée chiffrée (Keystore Android) ;
    « Autre boîtier », « Oublier » ;
  - en cas d'échec : cause et vérifications courantes (veille, clé, autorisation Android, distance).

# ZRemote 0.9.1

- Veille du boîtier : la liaison n'est plus abandonnée. Passé les essais rapides, l'appli attend le réveil sans limite
  (un essai toutes les 5 s, sans fenêtre système de recherche Wi-Fi tant que le boîtier n'émet pas) et reprend seule ;
  la visée indique « Boîtier en veille » et rappelle comment l'éviter (réglage c3, délai de mise en veille).
- Groupe d'exposition : libellé et valeur centrés dans la case active (marges régulières dans la pilule).

# ZRemote 0.9.0

- Nouveau design « instrument expressif » (Material 3 Expressive) :
  - visée en tête sur un fond d'ambiance tiré de l'image, commandes posées dessus en **verre dépoli**
    (flou réel sous Android 12 et plus, voile sombre avant) ;
  - exposition en groupe de boutons connectés : la case active devient une pilule ambre et pilote la molette ;
  - molette de réglage : valeur en grand, voisines de part et d'autre, défilement au glisser avec vibration à
    chaque cran, réglage au lâcher ; flèches pour un cran ;
  - suggestion d'exposition tirée de l'histogramme (hautes lumières brûlées, ombres bouchées), appliquée d'un toucher ;
  - barre d'outils flottante (galerie, niveau Simple/Avancé/Pro en menu, outils) et déclencheur festonné
    qui s'arrondit à l'appui (rouge pendant l'enregistrement vidéo) ;
  - une seule police variable embarquée, Roboto Flex (OFL) : étroite pour les valeurs, large pour les titres.
- Écran de connexion : grand titre, choix en tuiles (câble USB-C, Wi-Fi direct, démo), Wi-Fi guidé dans une feuille arrondie.

# ZRemote 0.8.0

- Connexion Wi-Fi guidée selon le manuel du Z6III : marche à suivre en 4 étapes sur le boîtier
  (profil « Connexion directe à l'ordinateur »), dépliée à la première utilisation.
- Recherche du réseau du boîtier : un appui liste les réseaux proches (boîtiers probables en tête), un autre le choisit.
- Mode routeur (boîtier sur le réseau du lieu) rangé dans « Options avancées » ; réglage mémorisé.
- Pilotage par câble USB : boîtier Nikon branché détecté automatiquement (y compris à l'ouverture de
  l'application), proposition de bascule ; une fois acceptée, toutes les commandes passent par le câble
  (PTP sur USB : visée plus fluide, transferts plus rapides). Débranchement : retour à l'écran de connexion.
- Indicateur « Liaison USB » dans la barre d'état.

# ZRemote 0.7.0

- Nouveau design : fonds graphite étagés, ambre réservé à l'action principale et à l'état actif,
  chiffres à chasse fixe pour les valeurs d'exposition, jeu d'icônes dessiné propre à l'application.
- Écran de connexion : marque (diaphragme), marche à suivre illustrée, erreur dans un encadré, démo en alternative.
- Visée : barre d'état avec jauge de batterie et bouton Quitter en icône, déclencheur animé à l'appui,
  Galerie et Outils en pastilles avec badge des transferts, pastille AF attachée sous l'image.
- Mode Simple : lecture de l'exposition façon écran de contrôle (une colonne par réglage), scènes illustrées.
- Galerie : en-tête à icônes, vignettes arrondies, sélection cochée.
- Correction : le message « Liaison perdue, reconnexion en cours… » n'est plus tronqué.
- Icône de l'application assortie à la nouvelle marque.

# ZRemote 0.6.1

- Correction : fermeture possible au lancement (une fois sur quelques-unes, selon le téléphone). Une tâche de fond
  de la session démarrait avant que l'état qu'elle surveille soit créé.

# ZRemote 0.6.0

- Mise au point : bouton ◎ sous la visée et panneau illustré — sujet immobile (AF-S), en mouvement (AF-C) ou manuel (MF),
  zone AF (point unique, zone large, suivi 3D, suivi du sujet, zone automatique…), détection du sujet (personnes, animaux,
  oiseaux, véhicules, avions), « Faire le point maintenant », mise au point manuelle motorisée avec peaking.
- La zone AF du boîtier est dessinée sur la visée et suit le sujet en AF-C.
- Les scènes du mode Simple règlent aussi la mise au point ; nouvelle scène Animaux.
- Galerie : suppression de fichiers (appui long pour en sélectionner plusieurs, confirmation).
- Mode démo : la balle est un sujet de test (plus lente) ; la netteté de l'image suit la mise au point.
- Le panneau de mise au point s'ouvre à mi-hauteur : la visée reste visible pendant le réglage.
- Vérifié sur émulateur Android 14 avec l'APK signée : démo, panneau de mise au point, suivi AF-C de la balle.
- Codes Nikon de mise au point à confirmer sur le boîtier (hypothèses H23-H24, docs/focus).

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
