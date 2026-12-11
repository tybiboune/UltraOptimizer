package dev.zremote.camera

import dev.zremote.camera.Synth.Mover
import dev.zremote.camera.Synth.Scenario
import dev.zremote.camera.Synth.bounce
import dev.zremote.camera.Synth.erratic
import dev.zremote.camera.Synth.loop
import dev.zremote.camera.Synth.orbit
import dev.zremote.camera.Synth.rgb
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Suivi éprouvé sur des visées synthétiques : chaque type de sujet, dans des mouvements, des fonds et des obstacles
 * qui le mettent en difficulté. Exigence commune : ne jamais s'accrocher durablement à autre chose (c'est là que le
 * boîtier ferait le point ailleurs) ; puis suivre l'essentiel des images où le sujet est visible.
 */
class TrackerScenesTest {
    private class Case(val sc: Scenario, val minSuccess: Double, val maxWrong: Int = 2)

    private val cases = listOf(
        // Objets, balle
        Case(Scenario("balle · ciel · orbite", Mover(Synth.ball(), orbit(80.0, 53.0, 50.0, 28.0, 1.6)), Synth.sky), .97),
        Case(Scenario("balle · nuit bruitée", Mover(Synth.ball(rgb(240, 200, 120)), orbit(80.0, 53.0, 45.0, 25.0, 1.4)), Synth.night, noise = 9.0, gain = { .55 }), .9),
        Case(Scenario("objet · table encombrée · tremblé", Mover(Synth.box(), erratic(3, 70.0, 50.0, 25.0, 3.0, 8.0)), Synth.table,
            pan = { t -> 3 * kotlin.math.sin(t * 9) }), .9),
        // Véhicules
        Case(Scenario("voiture · route · rapide", Mover(Synth.car(), loop(80.0, 70.0, 62.0, 8.0, 1.4)), Synth.road, TrackProfile.VEHICLE), .95),
        Case(Scenario("voiture · ville · poteaux", Mover(Synth.car(rgb(230, 230, 235)), loop(80.0, 75.0, 60.0, 6.0, 1.0)), Synth.city, TrackProfile.VEHICLE,
            occluders = listOf(Synth.pole(60.0, 4.0), Synth.pole(115.0, 5.0))), .9),
        Case(Scenario("voiture · derrière un mur", Mover(Synth.car(rgb(30, 80, 190)), loop(80.0, 75.0, 60.0, 5.0, .9)), Synth.road, TrackProfile.VEHICLE,
            occluders = listOf(Synth.wall(70.0, 96.0, 50.0))), .85),
        Case(Scenario("voiture · approche ×2,5", Mover(Synth.car(), bounce(40.0, 60.0, 8.0, s = { t -> .6 + .2 * t }, margin = 40.0)), Synth.road, TrackProfile.VEHICLE, seconds = 7.0), .9),
        Case(Scenario("voiture rouge · mur rouge", Mover(Synth.car(rgb(190, 45, 40)), loop(80.0, 60.0, 60.0, 15.0, 1.0)), Synth.redWall, TrackProfile.VEHICLE), .9),
        Case(Scenario("deux voitures identiques se croisent", Mover(Synth.car(), loop(80.0, 74.0, 60.0, 4.0, 1.0)), Synth.road, TrackProfile.VEHICLE,
            decoys = listOf(Mover(Synth.car(), loop(80.0, 64.0, 60.0, 4.0, 1.0, dir = -1.0)))), .9),
        Case(Scenario("moto · accélération + flou", Mover(Synth.car(rgb(240, 200, 30)), loop(80.0, 70.0, 60.0, 6.0, .6, acc = .24)), Synth.road, TrackProfile.VEHICLE, blur = true), .9),
        Case(Scenario("voiture · panoramique", Mover(Synth.car(), bounce(78.0, 70.0, 3.0)), Synth.city, TrackProfile.VEHICLE, pan = { t -> 70 * t }), .95),
        // Personnes, visages
        Case(Scenario("piéton · parc · arbres", Mover(Synth.person(), bounce(20.0, 62.0, 22.0, gait = 9.0, bob = .8)), Synth.field, TrackProfile.PERSON,
            occluders = listOf(Synth.pole(55.0, 4.0, rgb(90, 65, 40)), Synth.pole(110.0, 6.0, rgb(90, 65, 40)))), .9),
        Case(Scenario("coureur · croise un autre coureur", Mover(Synth.person(rgb(210, 40, 40)), bounce(25.0, 60.0, 45.0, gait = 14.0, bob = 1.5)), Synth.city, TrackProfile.PERSON,
            decoys = listOf(Mover(Synth.person(rgb(40, 90, 200)), bounce(140.0, 58.0, -40.0, gait = 13.0, bob = 1.5)))), .9),
        Case(Scenario("silhouette · contre-jour", Mover(Synth.person(rgb(40, 40, 50), rgb(30, 30, 35)), bounce(20.0, 60.0, 30.0, gait = 10.0)), Synth.sky, TrackProfile.PERSON,
            gain = { .5 }, noise = 6.0), .9),
        Case(Scenario("piéton · palissade", Mover(Synth.person(rgb(220, 200, 40)), bounce(20.0, 62.0, 25.0, gait = 9.0)), Synth.field, TrackProfile.PERSON,
            occluders = listOf(Synth.fence(9.0, 2.0, 50.0))), .85),
        Case(Scenario("visage · tourne la tête", Mover(Synth.face(), orbit(80.0, 50.0, 25.0, 8.0, 1.0, s = { 1.5 }, gait = 2.5)), Synth.room, TrackProfile.PERSON), .95),
        Case(Scenario("visage · deux visages", Mover(Synth.face(), bounce(50.0, 50.0, 18.0, margin = 25.0, s = { 1.4 }, gait = 3.0)), Synth.room, TrackProfile.PERSON,
            decoys = listOf(Mover(Synth.face(rgb(215, 170, 140), rgb(30, 25, 20)), { _ -> Synth.Pose(100.0, 55.0, 1.4) }))), .9),
        Case(Scenario("visage · lumière qui baisse", Mover(Synth.face(), orbit(80.0, 50.0, 20.0, 10.0, 1.3, s = { 1.5 }, gait = 2.0)), Synth.room, TrackProfile.PERSON,
            gain = { t -> 1.0 - .07 * t }, noise = 4.0), .95),
        // Animaux, oiseaux, avions
        Case(Scenario("chien · herbe · zigzag", Mover(Synth.dog(), erratic(5, 40.0, 70.0, 45.0, 4.0, 8.0, gait = 16.0)), Synth.field, TrackProfile.ANIMAL), .9),
        Case(Scenario("chien · terre de même teinte", Mover(Synth.dog(rgb(105, 66, 36)), erratic(6, 40.0, 60.0, 35.0, 3.0, 8.0, gait = 14.0)), Synth.dirt, TrackProfile.ANIMAL), .85),
        Case(Scenario("chien · buissons", Mover(Synth.dog(rgb(220, 200, 170)), bounce(20.0, 70.0, 40.0, gait = 15.0)), Synth.field, TrackProfile.ANIMAL,
            occluders = listOf(Synth.bushes(72.0))), .8),
        Case(Scenario("oiseau · ciel · vol erratique", Mover(Synth.bird(), erratic(7, 40.0, 40.0, 50.0, 5.0, 8.0, gait = 25.0)), Synth.sky, TrackProfile.BIRD), .9),
        Case(Scenario("oiseau · forêt", Mover(Synth.bird(rgb(220, 60, 40)), erratic(8, 50.0, 40.0, 35.0, 4.0, 8.0, gait = 25.0)), Synth.forest, TrackProfile.BIRD), .85),
        // Limite connue : avion fin, flou et qui pivote sur ciel nuageux — échecs surtout en « perdu » (sûr), peu de fausses cibles
        Case(Scenario("avion · ciel · rapide + flou", Mover(Synth.plane(), loop(80.0, 53.0, 55.0, 30.0, 1.2, heading = true, a0 = 1.2)), Synth.sky, TrackProfile.AIRPLANE, blur = true), .35, maxWrong = 4),
        Case(Scenario("avion · traverse un nuage", Mover(Synth.plane(), loop(80.0, 53.0, 55.0, 25.0, .8, heading = true, a0 = 1.0)), Synth.sky, TrackProfile.AIRPLANE,
            occluders = listOf(Synth.cloud(80.0, 28.0, 14.0, 14.0))), .5, maxWrong = 7),
    )

    @Test
    fun `chaque type de sujet est suivi dans des scenes difficiles`() {
        val results = cases.map { it to Synth.run(it.sc) }
        results.forEach { (_, r) -> println("SUIVI $r") }
        val total = results.sumOf { it.second.ok }.toDouble() / results.sumOf { it.second.visible }
        println("SUIVI TOTAL réussite %.1f %% · fausse cible %d".format(total * 100, results.sumOf { it.second.wrong }))
        val bad = results.filter { (c, r) -> r.success < c.minSuccess || r.wrong > c.maxWrong }
        assertTrue(bad.isEmpty(), bad.joinToString("\n") { (c, r) -> "attendu ≥ ${(c.minSuccess * 100).toInt()} %, ≤ ${c.maxWrong} fausses : $r" })
    }
}
