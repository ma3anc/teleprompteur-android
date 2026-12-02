package com.makancamara.teleprompteur

import android.content.Context

/** Réglages et texte, conservés entre deux ouvertures de l'application. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("teleprompteur", Context.MODE_PRIVATE)

    var script: String
        get() = sp.getString("script", null) ?: TEXTE_EXEMPLE
        set(v) = sp.edit().putString("script", v).apply()

    var fontSize: Float
        get() = sp.getFloat("fontSize", 30f)
        set(v) = sp.edit().putFloat("fontSize", v).apply()

    var speed: Int
        get() = sp.getInt("speed", 6)
        set(v) = sp.edit().putInt("speed", v).apply()

    var countdown: Int
        get() = sp.getInt("countdown", 3)
        set(v) = sp.edit().putInt("countdown", v).apply()

    var landscape: Boolean
        get() = sp.getBoolean("landscape", true)
        set(v) = sp.edit().putBoolean("landscape", v).apply()

    var frontCamera: Boolean
        get() = sp.getBoolean("frontCamera", true)
        set(v) = sp.edit().putBoolean("frontCamera", v).apply()

    var lastVideo: String?
        get() = sp.getString("lastVideo", null)
        set(v) = sp.edit().putString("lastVideo", v).apply()

    companion object {
        const val TEXTE_EXEMPLE = """Bienvenue dans votre téléprompteur.

Appuyez sur « Texte » pour coller ou écrire votre script.

Avant de filmer, lancez l'enregistrement du son sur l'iPhone, puis frappez une fois dans vos mains au début de la prise.

Appuyez sur le bouton rouge : après le compte à rebours, la vidéo démarre et le texte défile tout seul.

Ensuite, ouvrez « Remplacer le son » pour mettre le son de l'iPhone dans la vidéo."""
    }
}
