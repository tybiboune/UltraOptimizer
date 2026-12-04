# Connexion au Nikon Z6III

## Wi-Fi — connexion directe (recommandée)

Procédure du manuel Nikon (« Connexion à l'ordinateur » en point d'accès), reprise dans l'application :

1. Menu Réseau › Connexion à l'ordinateur › Paramètres réseau › Créer un profil, puis nommer le profil.
2. Choisir « Connexion directe à l'ordinateur » : le boîtier affiche son SSID et sa clé de chiffrement.
3. Revenir dans « Connexion à l'ordinateur » et activer la connexion avec ce profil (commande de l'appareil).
4. Dans ZRemote : l'assistant (une étape par écran, comme l'appli Nikon SnapBridge) cherche les réseaux
   d'office et choisit le boîtier s'il est seul à proximité ; saisir la clé, Connecter.

Ensuite, la carte « Votre boîtier » reconnecte d'un appui : la clé est retenue, chiffrée par une clé du
Keystore Android (jamais en clair, illisible sur un autre appareil, exclue des sauvegardes). « Oublier »
efface réseau et clé ; « Autre boîtier » relance l'assistant.

Le téléphone rejoint ce réseau sans en faire son réseau par défaut (`WifiNetworkSpecifier`) :
les données mobiles restent actives. Adresse du boîtier : 192.168.1.1 par défaut (modifiable
dans « Options avancées »).

Sources : manuel en ligne Nikon Z6III — [connexion sans fil à un ordinateur](https://onlinemanual.nikonimglib.com/z6III/en/computers_connecting_via_wireless_lan_93.html),
[menu Connexion à l'ordinateur](https://onlinemanual.nikonimglib.com/z6III/en/nwm_connect_to_computer_364.html).

## Veille du boîtier

Quand le délai de mise en veille du boîtier expire, il coupe son Wi-Fi et la liaison tombe.
ZRemote ne l'abandonne pas : après quelques essais rapides, il affiche « Boîtier en veille » et
réessaie toutes les 5 s, sans limite. En Wi-Fi direct, il attend que le réseau du boîtier
réapparaisse avant de le redemander à Android. Un appui à mi-course sur le déclencheur réveille le
boîtier et la liaison reprend d'elle-même.

Pour éviter la veille pendant une séance : réglage personnalisé **c3 Délai d'extinction**, allonger
le **délai de mise en veille** (au prix de l'autonomie).

## Wi-Fi — mode routeur

« Options avancées › Via le routeur du lieu » : le boîtier et le téléphone sont sur le même réseau ;
seule l'adresse IP du boîtier est demandée (affichée par le boîtier une fois connecté).

## USB

Le Z6III expose PTP sur USB lorsque le menu Réseau › USB est sur **MTP/PTP** (réglage par défaut,
celui prévu pour ordinateurs et appareils Android) — voir [Connexion USB](https://onlinemanual.nikonimglib.com/z6III/en/nwm_usb_data_connection_377.html).
Câble USB-C vers USB-C (ou adaptateur OTG). À la détection, ZRemote propose de piloter par le câble ;
toutes les opérations (réglages, déclenchement, visée, transferts, événements) passent alors par
l'interface « Still Image » du boîtier. Au débranchement, la session s'arrête proprement.

## Points non vérifiés sur boîtier réel

- Libellés français exacts des menus (traduits du manuel anglais).
- Coexistence Wi-Fi + USB sur le boîtier (l'application n'utilise qu'une liaison à la fois).
- Débit réel de la visée par USB.
- Effet sur le délai de mise en veille des échanges PTP/IP périodiques de ZRemote (sondage d'événements, présence) ;
  reprise du Wi-Fi par le boîtier à son réveil.
