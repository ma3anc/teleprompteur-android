package com.makancamara.teleprompteur

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Calcul pur (sans Android) du décalage entre deux enregistrements du même son.
 * Les enveloppes sont des énergies par milliseconde.
 * Résultat : offsetMs = de combien de ms l'événement arrive plus tard dans B (iPhone) que dans A (vidéo).
 */
object SyncMath {

    data class Match(val offsetMs: Long, val confidence: Double)

    /** Énergie lissée (fenêtre 10 ms) puis attaques positives (débuts de syllabes, clap). */
    fun onsets(energyPerMs: FloatArray): FloatArray {
        val n = energyPerMs.size
        val smooth = FloatArray(n)
        var acc = 0.0
        val w = 10
        for (i in 0 until n) {
            acc += energyPerMs[i]
            if (i >= w) acc -= energyPerMs[i - w]
            smooth[i] = sqrt(max(acc, 0.0) / min(i + 1, w)).toFloat()
        }
        val out = FloatArray(n)
        for (i in 1 until n) out[i] = max(0f, smooth[i] - smooth[i - 1])
        return out
    }

    private fun downsample(x: FloatArray, f: Int): FloatArray {
        val out = FloatArray(x.size / f)
        for (i in out.indices) {
            var s = 0f
            for (k in 0 until f) s += x[i * f + k]
            out[i] = s
        }
        return out
    }

    /** Corrélation normalisée de a et b pour un décalage lag (b[i+lag] ~ a[i]). */
    private fun corr(a: FloatArray, b: FloatArray, lag: Int, minOverlap: Int): Double {
        val start = max(0, -lag)
        val end = min(a.size, b.size - lag)
        if (end - start < minOverlap) return 0.0
        var sab = 0.0; var saa = 0.0; var sbb = 0.0
        for (i in start until end) {
            val x = a[i].toDouble(); val y = b[i + lag].toDouble()
            sab += x * y; saa += x * x; sbb += y * y
        }
        if (saa <= 0.0 || sbb <= 0.0) return 0.0
        return sab / sqrt(saa * sbb)
    }

    fun findOffset(videoEnergy: FloatArray, phoneEnergy: FloatArray): Match {
        val a = onsets(videoEnergy)
        val b = onsets(phoneEnergy)
        val ca = downsample(a, 10)          // 10 ms par case
        val cb = downsample(b, 10)
        if (ca.size < 300 || cb.size < 300) return Match(0, 0.0)

        val minLag = -ca.size / 2
        val maxLag = cb.size - 300
        val minOverlap = min(500, min(ca.size, cb.size) / 2)
        val scores = DoubleArray(maxLag - minLag + 1)
        var bestLag = 0; var best = -1.0
        for (lag in minLag..maxLag) {
            val c = corr(ca, cb, lag, minOverlap)
            scores[lag - minLag] = c
            if (c > best) { best = c; bestLag = lag }
        }
        // Deuxième meilleur pic, à plus de 0,5 s du premier : sert d'indice de confiance.
        var second = 0.0
        for (i in scores.indices) {
            val lag = i + minLag
            if (kotlin.math.abs(lag - bestLag) > 50 && scores[i] > second) second = scores[i]
        }
        // Affinage à la milliseconde.
        var fineLag = bestLag * 10; var fineBest = -1.0
        for (lag in bestLag * 10 - 15..bestLag * 10 + 15) {
            val c = corr(a, b, lag, minOverlap * 10)
            if (c > fineBest) { fineBest = c; fineLag = lag }
        }
        val confidence = if (second > 0) best / second else 10.0
        return Match(fineLag.toLong(), confidence)
    }
}
