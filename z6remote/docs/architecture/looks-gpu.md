# Looks : rendu GPU dans la version finale

Décision du 4 décembre 2026 : **tous les filtres (looks, aides de visée, vignettes, relecture, pleine définition)
passent par le GPU du téléphone ou de la tablette**, pour une prévisualisation temps réel fluide. Le calcul CPU actuel
reste comme référence des tests et comme secours.

## Aujourd'hui

- La maquette `docs/maquettes/looks.html` calcule tout en **WebGL** (un seul fragment shader) : visée, vignettes,
  relecture. Coût mesuré dans le navigateur, image 585×390 : 0,1 ms (Naturel) à 1,6 ms (Miniature) par image.
- L'appli (`AppViewModel.decode` → `LookImaging.render`) calcule le look **sur le CPU**, à chaque image de visée :
  décodage JPEG en `Bitmap`, `getPixels`, LUT 3D 33³ + effets en Kotlin (`LookRenderer`), nouveau `Bitmap`, puis
  affichage Compose. Plusieurs copies mémoire et une allocation par image ; le coût monte avec les effets spatiaux
  (halo, et demain lueur, clarté, miniature) et avec la taille de la visée.

## Cible

```
JPEG de visée (Wi-Fi/USB, ~30 i/s)
  └─ décodage matériel (ImageDecoder → HardwareBuffer, Bitmap réutilisé sinon)
       └─ texture GL (EGLImage depuis le HardwareBuffer : pas de copie CPU)
            └─ passe 1 : couleur  = LUT 3D (sampler3D 33³) + courbe → texture intermédiaire
            └─ passe 2 : position = grain, fuite, vignettage, halo, lueur, clarté, miniature, voile,
                                    couleur partielle, cadre, avant · après → surface d'affichage
                 └─ aides (fausses couleurs, LUT de visée, focus peaking, zébras) : mêmes passes, autres shaders
```

### Choix techniques

| Sujet | Choix | Raison |
|---|---|---|
| API | **OpenGL ES 3.0** (minSdk 29 : toujours présent) | `sampler3D` pour la LUT, FBO, textures flottantes ; Vulkan seulement si un besoin apparaît |
| Affichage | `SurfaceView` (ou `TextureView` si animation Compose nécessaire) dans un `AndroidView`, fil GL dédié | pas de passage par `Bitmap`/`ImageBitmap` à chaque image |
| Entrée | `ImageDecoder` + `HardwareBuffer` → `EGLImageKHR` ; repli `GLUtils.texSubImage2D` sur un `Bitmap` réutilisé (`inBitmap`) | zéro ou une copie par image, aucune allocation |
| Couleur | la LUT 3D est **cuite sur le GPU** (33 tranches rendues dans une texture 3D) à chaque changement de recette | la recette reste du code shader unique ; plus de calcul CPU au réglage |
| Couleur par teinte, densité, retenue des couleurs vives, ambiance d'une photo | intégrées à la LUT (elles ne dépendent que de la couleur) | coût nul par pixel : une lecture de texture |
| Effets de position | fragment shader, uniformes dans un UBO | identiques à la maquette |
| Flous (halo, lueur, clarté, miniature) | pyramide de mipmaps ou flou séparable 2 passes en demi-résolution | coût constant quel que soit le rayon |
| Vignettes du carrousel | un atlas FBO (une vignette par look, 120 px) re-rendu à basse cadence (≈ 4 i/s) | vignettes vivantes sans saturer le GPU |
| Tablette | rendu à la taille affichée (plafonnée à la définition de la visée), mise à l'échelle linéaire | même fluidité sur grand écran |
| Ambiance d'une photo (statistiques) | réduction par mipmaps sur GPU, ou CPU sur 64 px (négligeable) | — |
| Pleine définition (24 Mpx) | GPU par **tuiles** (ex. 2048², bordure de recouvrement pour les flous), `glReadPixels` asynchrone (PBO), encodage JPEG, EXIF recopié | même rendu que la visée, quelques centaines de ms |
| Cadence | rendu seulement à l'arrivée d'une image de visée ou d'un réglage ; grain renouvelé avec l'image | batterie |

### Garde-fous

- **Même shader** pour visée, vignettes, relecture et pleine définition : l'aperçu montre exactement le résultat.
- **Référence CPU** (`LookRenderer`) conservée : tests unitaires en CI (pas de GPU en CI), et secours si le contexte
  GL échoue. Un test instrumenté sur téléphone compare GPU et CPU (écart ≤ 2 niveaux sur 255).
- Repli automatique en mode « allégé » (couleurs seules, sans effets de position) si le temps de rendu dépasse
  le budget d'une image (33 ms), mesuré en continu.
- Précision : textures RGBA8 en entrée/sortie, `highp` dans les shaders, LUT en RGBA16F si disponible.

## État (4 décembre 2026)

- Fait : `LookGpu` (contexte EGL hors écran, fil dédié) calcule looks, vignettes, relecture, pleine définition par
  bandes, et les aides de visée (fausses couleurs, LUT .cube, focus peaking, zébras, image réduite de l'histogramme)
  en une passe par image. La LUT du look est cuite sur le CPU (33³, seulement quand la recette change) puis envoyée
  en texture 3D ; fuite et voile sont des cartes calculées une fois.
- Fait aussi : visée dessinée directement dans une `TextureView` (surface EGL du même contexte), rideau et appui long
  dans le shader ; seule une version de 320 px est relue (verre, histogramme, aides).
- Reste : décodage matériel (`HardwareBuffer`), vignettes en atlas, cuisson de la LUT sur le GPU, test instrumenté
  GPU = CPU sur appareil.

## Étapes

1. **Visionneuse GL** : `SurfaceView` + fil GL, texture de visée, LUT 3D cuite sur GPU (couleur seule) ; mesure du
   temps par image affiché en mode développeur.
2. **Effets de position** : port du shader de la maquette (grain, fuites, vignettage, halo, cadres, avant · après),
   puis les nouveaux (lueur, clarté, miniature, voile périmé, couleur partielle, grain dans les ombres).
3. **Aides de visée sur GPU** : fausses couleurs, LUT de visée, focus peaking, zébras, histogramme (réduction GPU).
4. **Vignettes** en atlas, **relecture** et **avant · après** sur le même moteur.
5. **Pleine définition** par tuiles ; le CPU devient le secours.
6. Test instrumenté GPU = CPU sur appareil réel, et mesure sur un téléphone d'entrée de gamme et une tablette.
