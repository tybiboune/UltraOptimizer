package dev.zremote.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SubjectGuessTest {
    private fun box(label: String, score: Float, x: Float, y: Float, w: Float, h: Float) = Detected(label, score, x, y, x + w, y + h)

    @Test
    fun `categories COCO vers detection de sujet du boitier`() {
        assertEquals(AfSubject.PEOPLE, SubjectGuess.subjectOf("person"))
        assertEquals(AfSubject.BIRDS, SubjectGuess.subjectOf("bird"))
        assertEquals(AfSubject.AIRPLANES, SubjectGuess.subjectOf("airplane"))
        for (a in listOf("cat", "dog", "horse", "cow", "zebra")) assertEquals(AfSubject.ANIMALS, SubjectGuess.subjectOf(a))
        for (v in listOf("car", "Truck", "motorcycle", "bicycle", "train", "bus", "boat")) assertEquals(AfSubject.VEHICLES, SubjectGuess.subjectOf(v))
        assertNull(SubjectGuess.subjectOf("cup"))
    }

    @Test
    fun `le plus petit objet net sous le doigt l'emporte`() {
        val person = box("person", .9f, .2f, .1f, .5f, .85f)
        val dog = box("dog", .7f, .45f, .6f, .2f, .3f)   // chien en laisse, devant la personne
        val found = listOf(person, dog)
        assertEquals(dog, SubjectGuess.pick(found, .55f, .75f))
        assertEquals(person, SubjectGuess.pick(found, .3f, .3f))
    }

    @Test
    fun `une detection faible dans un sujet net ne le detourne pas`() {
        // Sortie réelle d'EfficientDet-Lite0 sur l'image « astronaut » (512 × 512) : personne 0,86, bouteille 0,36, bol 0,23
        fun px(l: String, s: Float, x: Int, y: Int, w: Int, h: Int) = box(l, s, x / 512f, y / 512f, w / 512f, h / 512f)
        val found = listOf(px("person", .86f, 6, 17, 357, 497), px("bottle", .36f, 356, 74, 88, 234), px("bowl", .23f, 264, 342, 239, 166))
        assertEquals("person", SubjectGuess.pick(found, 360 / 512f, 190 / 512f)?.label)   // bord de la bouteille, sur la personne
        assertEquals("person", SubjectGuess.pick(found, 180 / 512f, 120 / 512f)?.label)   // visage
        assertEquals("bottle", SubjectGuess.pick(found, 430 / 512f, 250 / 512f)?.label)   // bouteille seule
    }

    @Test
    fun `le toucher au milieu d'une voiture la vise, pas le passager dont le cadre l'effleure`() {
        // Cas d'erreur le plus fréquent du banc COCO : le plus petit cadre (passager) contient le toucher, mais sur son bord
        val car = box("car", .9f, .20f, .40f, .50f, .30f)
        val passenger = box("person", .8f, .42f, .38f, .10f, .22f)
        assertEquals("car", SubjectGuess.pick(listOf(car, passenger), .45f, .58f)?.label)   // dans le cadre du passager, sur son bord
        // Toucher au cœur du passager : c'est lui
        assertEquals("person", SubjectGuess.pick(listOf(car, passenger), .47f, .49f)?.label)
    }

    @Test
    fun `toucher a cote d'un petit sujet, ou loin de tout`() {
        val bird = box("bird", .6f, .70f, .20f, .04f, .03f)
        assertEquals(bird, SubjectGuess.pick(listOf(bird), .78f, .22f))   // à 0,04 du cadre
        assertNull(SubjectGuess.pick(listOf(bird), .30f, .70f))
        assertNull(SubjectGuess.pick(listOf(box("bird", .1f, .7f, .2f, .04f, .03f)), .72f, .21f))   // trop incertain
        assertNull(SubjectGuess.pick(emptyList(), .5f, .5f))
    }

    @Test
    fun `recadrage autour du toucher d'abord, image entiere si le sujet deborde`() {
        val cropBox = box("", 0f, .5f, .2f, .33f, .5f)
        // Chat lointain : « cerf-volant » sur l'image entière (cas réel du banc EfficientDet), chat dans le recadrage
        val kite = box("kite", .75f, .64f, .40f, .06f, .09f)
        val cat = box("cat", .77f, .645f, .41f, .055f, .08f)
        assertEquals("cat", SubjectGuess.pick(listOf(kite), listOf(cat), cropBox, .67f, .45f)?.label)
        // Sujet plus grand que le recadrage : coupé par ses bords, l'image entière décide
        val cutCar = box("truck", .5f, .5f, .2f, .33f, .5f)
        val bus = box("bus", .8f, .3f, .1f, .6f, .7f)
        assertEquals("bus", SubjectGuess.pick(listOf(bus), listOf(cutCar), cropBox, .66f, .45f)?.label)
        // Sujet coupé par le recadrage mais rien sur l'image entière : le recadrage reste la meilleure piste
        assertEquals("truck", SubjectGuess.pick(emptyList(), listOf(cutCar), cropBox, .66f, .45f)?.label)
        assertFalse(SubjectGuess.cropSuffices(listOf(cutCar), cropBox, .66f, .45f))
        assertTrue(SubjectGuess.cropSuffices(listOf(cat), cropBox, .67f, .45f))
        // Rien dans le recadrage
        assertEquals("bus", SubjectGuess.pick(listOf(bus), emptyList(), cropBox, .66f, .45f)?.label)
    }

    @Test
    fun `vote sur plusieurs images`() {
        val car = box("car", .8f, 0f, 0f, .1f, .1f)
        SubjectGuess.Vote().apply { assertEquals(AfSubject.VEHICLES, add(car)); assertTrue(done) }

        val weakBird = box("bird", .4f, 0f, 0f, .1f, .1f)
        SubjectGuess.Vote().apply {
            assertNull(add(weakBird)); assertFalse(done)
            assertEquals(AfSubject.BIRDS, add(weakBird))
        }

        // Oiseau ou avion ? Indécis tant qu'aucun ne devance nettement l'autre
        val plane = box("airplane", .45f, 0f, 0f, .1f, .1f)
        SubjectGuess.Vote().apply {
            add(box("bird", .5f, 0f, 0f, .1f, .1f)); add(plane)
            assertNull(decided)
            add(plane); add(plane)
            assertEquals(AfSubject.AIRPLANES, decided)
        }

        // Rien de reconnu : abandon après quelques images, le boîtier garde son réglage
        SubjectGuess.Vote(maxLooks = 3).apply { repeat(3) { add(null) }; assertTrue(done); assertNull(decided) }

        // Objet quelconque (tasse) : jamais retenu comme type de sujet
        SubjectGuess.Vote(maxLooks = 3).apply { repeat(3) { add(box("cup", .9f, 0f, 0f, .1f, .1f)) }; assertNull(decided) }
    }

    @Test
    fun `reglage le plus proche accepte par le boitier`() {
        val all = AfSubject.entries
        assertEquals(AfSubject.BIRDS, SubjectGuess.applicable(AfSubject.BIRDS, all))
        val noBirdNoPlane = listOf(AfSubject.AUTO, AfSubject.PEOPLE, AfSubject.ANIMALS, AfSubject.VEHICLES, AfSubject.OFF)
        assertEquals(AfSubject.ANIMALS, SubjectGuess.applicable(AfSubject.BIRDS, noBirdNoPlane))
        assertEquals(AfSubject.VEHICLES, SubjectGuess.applicable(AfSubject.AIRPLANES, noBirdNoPlane))
        assertEquals(AfSubject.AUTO, SubjectGuess.applicable(AfSubject.PEOPLE, listOf(AfSubject.AUTO, AfSubject.OFF)))
        assertNull(SubjectGuess.applicable(AfSubject.PEOPLE, listOf(AfSubject.OFF)))
    }

    @Test
    fun `le profil du suivi change en cours de route`() {
        val t = SubjectTracker()
        assertEquals(TrackProfile.GENERIC, t.profile)
        t.profile = TrackProfile.of(AfSubject.BIRDS)
        assertEquals(TrackProfile.BIRD, t.profile)
    }
}
