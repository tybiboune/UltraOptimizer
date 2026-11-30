# Phase 0 — recherche et faisabilité

**Objectif :** prouver qu'un client tiers peut piloter le Z6 III en Wi-Fi par PTP/IP, sans logiciel Nikon côté téléphone, et dresser l'inventaire réel des commandes disponibles.

## Hypothèses à trancher

| # | Hypothèse | Comment la vérifier | Outil |
|---|---|---|---|
| H1 | Le mode « Connecter à l'ordinateur » expose PTP/IP sur le port TCP 15740 | `zbench info` sur l'IP de l'appareil | zbench |
| H2 | L'appairage repose sur l'identité de l'initiateur (GUID, nom) et peut être reproduit | Capture de l'appairage Wireless Transmitter Utility (WTU) puis rejeu du même GUID avec `--guid` | Wireshark + zbench |
| H3 | Opérations Nikon disponibles en Wi-Fi : visée (0x9201/0x9203), déclenchement (0x9207), autofocus (0x90C1), mise au point manuelle (0x9204), vidéo (0x920A/0x920B) | Liste `info` ; essais `op`, `capture`, `liveview` | zbench |
| H4 | Écriture des propriétés d'exposition (0x5007, 0x500D, 0x500F, 0x5010) et propriétés Nikon 0xD… | `props` puis `set`, avec relecture | zbench |
| H5 | Cadence de visée en Wi-Fi ≥ 15 images/s, délai de déclenchement < 300 ms | `liveview 100`, `capture` | zbench, app sonde |
| H6 | Paramètres de 0x9207 (repris de libgphoto2) corrects sur Z6 III | `capture`, `capture --no-af`, trace | zbench |
| H7 | Le même fonctionnement depuis Android (sockets liées au réseau de l'appareil) | App sonde, `adb logcat` | app |
| H8 (repli) | Mode SnapBridge : commandes accessibles en PTP/IP | Capture du trafic SnapBridge (point d'accès du téléphone) | Wireshark |

## Procédure

1. **Inventaire direct** (aucune capture nécessaire) : boîtier en Réseau › Connecter à l'ordinateur, mode point d'accès. PC sur ce Wi-Fi, puis `zbench --trace info.log info`. Si InitFail ou fermeture de connexion : appairage requis, passer à l'étape 2.
2. **Capture de l'appairage** : voir [capture-guide.md](capture-guide.md). Rejouer avec `--guid <GUID capturé> --name <nom capturé>`.
3. **Inventaire complet** : `props inventaire.tsv`, `events 60` pendant qu'on manipule les molettes du boîtier.
4. **Essais fonctionnels** : `capture`, `liveview 100 lv/`, `set`, opérations brutes `op` pour l'autofocus, la mise au point manuelle et la vidéo.
5. **Validation Android** : app sonde sur téléphone, mêmes essais, mesure des images/s.
6. Consigner chaque résultat dans [findings.md](findings.md), avec trace jointe.

## Critères de passage (go / no-go)

- **Go :** H1, H2 (ou pas d'appairage requis), H3 (visée et déclenchement), H4 et H7 validées. Passage au MVP.
- **Go partiel :** l'appairage n'est pas reproductible, mais le mode SnapBridge (H8) permet la visée et le déclenchement. MVP réduit, puis réévaluation.
- **No-go :** aucune voie PTP/IP exploitable sans logiciel Nikon. Étudier le pilotage par USB-C (USB Host Android, même pile `core:ptp`) comme plan C.

## Livré dans ce dépôt

- Pile PTP/PTP/IP complète, testée : 32 tests (codec, paquets, intégration client ↔ simulateur, appairage simulé, pertes de connexion).
- `zbench` : inventaire, trace hexadécimale, opérations brutes.
- Simulateur : développement de l'interface sans boîtier ; option d'appairage par liste de GUID autorisés.
- App Android sonde : connexion par `WifiNetworkSpecifier`, GUID persistant, déclenchement, visée, inventaire, journal.
