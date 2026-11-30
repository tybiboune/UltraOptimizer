# Capturer le trafic PTP/IP de référence

Le but est d'obtenir les échanges entre le logiciel Nikon et le boîtier pour (1) comprendre l'appairage, (2) relever les opérations et paramètres réellement utilisés.

## Matériel

- Z6 III à jour, carte insérée, batterie chargée (mise en veille désactivée : Réglages › Délais d'extinction).
- PC Windows ou macOS avec NX Tether et Wireless Transmitter Utility (WTU), Wireshark.

## A. Appairage et pilotage depuis le PC (mode point d'accès)

1. Boîtier : Réseau › Connecter à l'ordinateur › Paramètres réseau › Créer un profil › Connexion directe au PC (point d'accès).
2. PC : rejoindre le SSID du boîtier. Wireshark sur l'interface Wi-Fi, filtre de capture `tcp port 15740 or udp port 5353 or udp port 1900`.
3. Lancer WTU, effectuer l'appairage. **Noter :** le nom d'hôte du PC, le moment exact de l'appairage, le code éventuellement affiché.
4. Lancer NX Tether ; dans l'ordre, en notant l'heure : visée on/off, déclenchement, changement d'ouverture, vitesse, ISO, correction, mode AF, zone AF, enregistrement vidéo 5 s.
5. Enregistrer `appairage_et_pilotage.pcapng`.

Filtre d'affichage utile : `tcp.port == 15740`. Wireshark décode PTP/IP nativement (dissecteur `ptpip`).

## B. Ce qu'il faut extraire

| Élément | Où le trouver |
|---|---|
| GUID et nom de l'initiateur | Premier paquet InitCommandRequest (type 1) |
| Réponse du boîtier, numéro de connexion | InitCommandAck (type 2) ou InitFail (type 5) |
| Échanges d'appairage hors PTP/IP éventuels | Autres ports TCP/UDP pendant l'appairage WTU (mDNS, SSDP, HTTP) |
| Séquence d'ouverture (OpenSession, opérations Nikon préalables) | Premiers OperationRequest (type 6) |
| Codes et paramètres de visée, déclenchement, autofocus | OperationRequest pendant l'étape 4 |
| Format de l'en-tête de visée | Données (type 10/12) de 0x9203 ou d'une variante |

## C. Rejouer avec zbench

```bash
zbench --host <ip> --guid <guid capturé> --name "<nom capturé>" --trace rejeu.log info
```

Comparer `rejeu.log` avec la capture : toute divergence dans la séquence d'ouverture est une piste.

## D. Mode SnapBridge (repli)

Même principe avec SnapBridge sur un téléphone Android : capture depuis un PC sur le même réseau (boîtier en mode réseau/STA) ou via `tcpdump` sur un téléphone de test rooté.

## Confidentialité

Les captures contiennent le numéro de série du boîtier et les noms d'hôte : elles ne sont pas versionnées (`*.pcapng` ignoré). N'en extraire que les éléments utiles dans `findings.md`.
