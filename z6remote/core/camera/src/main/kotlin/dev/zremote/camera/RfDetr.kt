package dev.zremote.camera

/**
 * Pré et post-traitement de RF-DETR-Nano (Roboflow, Apache 2.0) dans sa version LiteRT en deux graphes
 * (litert-community/RF-DETR-Nano-LiteRT) : image 384 × 384 normalisée ImageNet → graphe A (dorsale DINOv2 fenêtrée,
 * encodeur, propositions) → 300 meilleures propositions → graphe B (décodeur) → cadres et classes COCO.
 * Choisi sur banc COCO val2017 (toucher simulé au cœur de 890 objets) : 96 % de bonnes familles contre 91 % pour
 * EfficientDet-Lite0, deux fois moins d'erreurs de famille.
 */
object RfDetr {
    const val SIZE = 384
    const val PROPOSALS = 576
    const val QUERIES = 300
    const val CLASSES = 91
    const val MEMORY = 256
    private val MEAN = floatArrayOf(.485f, .456f, .406f)
    private val STD = floatArrayOf(.229f, .224f, .225f)

    /** Catégories COCO par identifiant (l'indice de classe du modèle est l'identifiant COCO). */
    val COCO: Array<String?> = arrayOfNulls<String>(CLASSES).also { a ->
        listOf(
            1 to "person", 2 to "bicycle", 3 to "car", 4 to "motorcycle", 5 to "airplane", 6 to "bus", 7 to "train", 8 to "truck",
            9 to "boat", 10 to "traffic light", 11 to "fire hydrant", 13 to "stop sign", 14 to "parking meter", 15 to "bench",
            16 to "bird", 17 to "cat", 18 to "dog", 19 to "horse", 20 to "sheep", 21 to "cow", 22 to "elephant", 23 to "bear",
            24 to "zebra", 25 to "giraffe", 27 to "backpack", 28 to "umbrella", 31 to "handbag", 32 to "tie", 33 to "suitcase",
            34 to "frisbee", 35 to "skis", 36 to "snowboard", 37 to "sports ball", 38 to "kite", 39 to "baseball bat",
            40 to "baseball glove", 41 to "skateboard", 42 to "surfboard", 43 to "tennis racket", 44 to "bottle", 46 to "wine glass",
            47 to "cup", 48 to "fork", 49 to "knife", 50 to "spoon", 51 to "bowl", 52 to "banana", 53 to "apple", 54 to "sandwich",
            55 to "orange", 56 to "broccoli", 57 to "carrot", 58 to "hot dog", 59 to "pizza", 60 to "donut", 61 to "cake",
            62 to "chair", 63 to "couch", 64 to "potted plant", 65 to "bed", 67 to "dining table", 70 to "toilet", 72 to "tv",
            73 to "laptop", 74 to "mouse", 75 to "remote", 76 to "keyboard", 77 to "cell phone", 78 to "microwave", 79 to "oven",
            80 to "toaster", 81 to "sink", 82 to "refrigerator", 84 to "book", 85 to "clock", 86 to "vase", 87 to "scissors",
            88 to "teddy bear", 89 to "hair drier", 90 to "toothbrush",
        ).forEach { (id, name) -> a[id] = name }
    }

    /** Entrée du graphe A, [1, 3, 384, 384] : pixels ARGB déjà réduits à 384 × 384, normalisés ImageNet, plans R, V, B. */
    fun input(argb: IntArray): FloatArray {
        val n = SIZE * SIZE
        require(argb.size == n) { "image ${SIZE}x$SIZE attendue" }
        val out = FloatArray(3 * n)
        for (i in 0 until n) {
            val c = argb[i]
            out[i] = ((c shr 16 and 255) / 255f - MEAN[0]) / STD[0]
            out[n + i] = ((c shr 8 and 255) / 255f - MEAN[1]) / STD[1]
            out[2 * n + i] = ((c and 255) / 255f - MEAN[2]) / STD[2]
        }
        return out
    }

    /** Requêtes du décodeur : coordonnées des [QUERIES] propositions de plus forte classe ([1, 300, 4]). */
    fun queries(encClass: FloatArray, encCoord: FloatArray): FloatArray {
        require(encClass.size == PROPOSALS * CLASSES && encCoord.size == PROPOSALS * 4)
        val best = FloatArray(PROPOSALS) { p -> var m = Float.NEGATIVE_INFINITY; for (k in 0 until CLASSES) m = maxOf(m, encClass[p * CLASSES + k]); m }
        val top = (0 until PROPOSALS).sortedByDescending { best[it] }.take(QUERIES)
        return FloatArray(QUERIES * 4).also { q -> top.forEachIndexed { i, p -> System.arraycopy(encCoord, p * 4, q, i * 4, 4) } }
    }

    /**
     * Objets du graphe B : [boxes] (cx, cy, l, h en part de l'image) et [logits] ([1, 300, 91]) ; les [keep] plus sûrs,
     * cadres rapportés à la zone ([x0], [y0], [w], [h]) de l'image entière (recadrage), en part de celle-ci.
     */
    fun decode(boxes: FloatArray, logits: FloatArray, keep: Int = 30, x0: Float = 0f, y0: Float = 0f, w: Float = 1f, h: Float = 1f): List<Detected> {
        require(boxes.size == QUERIES * 4 && logits.size == QUERIES * CLASSES)
        return (0 until QUERIES).mapNotNull { q ->
            var k = 0; var m = Float.NEGATIVE_INFINITY
            for (c in 0 until CLASSES) { val v = logits[q * CLASSES + c]; if (v > m) { m = v; k = c } }
            val name = COCO[k] ?: return@mapNotNull null
            val cx = boxes[q * 4]; val cy = boxes[q * 4 + 1]; val bw = boxes[q * 4 + 2]; val bh = boxes[q * 4 + 3]
            fun x(v: Float) = x0 + v.coerceIn(0f, 1f) * w
            fun y(v: Float) = y0 + v.coerceIn(0f, 1f) * h
            Detected(name, (1 / (1 + kotlin.math.exp(-m.toDouble()))).toFloat(), x(cx - bw / 2), y(cy - bh / 2), x(cx + bw / 2), y(cy + bh / 2))
        }.sortedByDescending { it.score }.take(keep)
    }
}
