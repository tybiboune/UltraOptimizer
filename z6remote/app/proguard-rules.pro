# smbj : bus d'événements mbassador par réflexion sur les méthodes annotées ; conservé tel quel
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
# Chemins optionnels non utilisés : filtres EL de mbassador, Kerberos (GSS) de smbj
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
# BouncyCastle : magasin de certificats LDAP inutilisé (seules les primitives MD4/HMAC servent, conservées par usage direct)
-dontwarn javax.naming.**
# commons-net : classes facultatives (Java EE)
-dontwarn org.apache.commons.net.**
# kotlinx.serialization : sérialiseurs générés des presets, scénarios et sauvegardes
-keepclassmembers class dev.zremote.** { *** Companion; }
-keepclasseswithmembers class dev.zremote.** { kotlinx.serialization.KSerializer serializer(...); }
# Simulateur embarqué (mode démo) : le rendu AWT n'est utilisé que sur JVM, jamais sur Android
-dontwarn java.awt.**
-dontwarn javax.imageio.**
# R8 en mode strict (défaut d'AGP 9) : « -keep class X » ne garde plus le constructeur implicite.
# Room instancie WorkDatabase_Impl (WorkManager, utilisé par le widget Glance) par réflexion au démarrage :
# sans ce constructeur, l'application se fermait immédiatement en version release.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
# Même principe pour les initialiseurs androidx.startup et les ViewModel créés par réflexion
-keep class * implements androidx.startup.Initializer { <init>(); }
-keepclassmembers class * extends androidx.lifecycle.ViewModel { <init>(...); }
# MediaPipe (mains) : classes appelées depuis le code natif (JNI) et messages protobuf lus par réflexion
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.mediapipe.**
-dontwarn com.google.protobuf.**
# LiteRT (reconnaissance du sujet touché) : classes créées ou appelées depuis le code natif (JNI : exceptions,
# exigences de tampons, types de tenseurs) ; ses règles fournies ne couvrent que org.tensorflow.lite
-keep class com.google.ai.edge.litert.** { *; }
-keep class org.tensorflow.lite.** { *; }
-dontwarn com.google.ai.edge.litert.**
# ML Kit (QR code Sony, visages, poses, détourage) : registres de composants instanciés par réflexion depuis le
# manifeste ; sans leur constructeur, BarcodeScanning.getClient() & co. reçoivent un composant nul et plantent
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
-keep class com.google.mlkit.vision.barcode.bundled.internal.** { *; }
