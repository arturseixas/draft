package app.applelogcam

import android.content.SharedPreferences

/**
 * Perfis de gravação. [out] é o modo do shader; [sdr] marca os que saem prontos para tela (Rec.709);
 * [gamut] é o espaço de cor que o editor precisa usar na entrada.
 */
enum class Profile(val label: String, val out: Int, val sdr: Boolean, val gamut: String) {
    LOGC4("LOGC4", 3, false, "ARRI LogC4 / AWG4"),
    LOGC3("LOGC3", 4, false, "ARRI LogC3 (EI 800) / AWG3"),
    APPLE_LOG("APPLE LOG", 0, false, "Apple Log / Rec.2020"),
    SLOG3("S-LOG3", 5, false, "Sony S-Log3 / S-Gamut3.Cine"),
    VLOG("V-LOG", 6, false, "Panasonic V-Log / V-Gamut"),
    HLG("HLG", 1, false, "Rec.2100 HLG"),
    ARRI709("ARRI 709", 7, true, "Rec.709 gamma 2.4"),
    REC709("REC.709", 2, true, "Rec.709")
}

/** Preferências que sobrevivem entre aberturas do app. */
class CamSettings(private val prefs: SharedPreferences) {
    var front = prefs.getBoolean("front", false)
    var height = prefs.getInt("height", 2160)
    var fps = prefs.getInt("fps", 30)
    // Antes o perfil era salvo pela posição (Apple Log, HLG, Rec.709); agora pelo nome.
    var profile: Profile = prefs.getString("profileName", null)?.let { n -> Profile.entries.firstOrNull { it.name == n } }
        ?: when (prefs.getInt("profile", -1)) {
            0 -> Profile.APPLE_LOG
            1 -> Profile.HLG
            2 -> Profile.REC709
            else -> Profile.LOGC4
        }
    var bitrateMbps = prefs.getInt("bitrate", 100)
    var audio = prefs.getBoolean("audio", true)
    var stabilization = prefs.getBoolean("stab", true)
    var sharpening = prefs.getBoolean("sharp", false)
    var noiseReduction = prefs.getInt("nr", 1)
    var antibanding = prefs.getInt("antiband", 2)
    var lut = prefs.getBoolean("lut", true)
    var zebra = prefs.getBoolean("zebra", false)
    var zebraLevel = prefs.getInt("zebraLevel", 95)
    var peaking = prefs.getBoolean("peaking", false)
    var falseColor = prefs.getBoolean("falseColor", false)
    var grid = prefs.getBoolean("grid", false)
    var frameLine = prefs.getInt("frameLine", 0)
    var shutterAngle = prefs.getBoolean("shutterAngle", true)
    var clip = prefs.getInt("clip", 1)
    var lastClip: String? = prefs.getString("lastClip", null)
    var vertical = prefs.getBoolean("vertical", false)
    var lutName: String? = prefs.getString("lutName", null)
    var lutBurn = prefs.getBoolean("lutBurn", false)
    var folders: Set<String> = HashSet(prefs.getStringSet("folders", emptySet()) ?: emptySet())
    var recordFolder: String = prefs.getString("recordFolder", "") ?: ""
    /** Renderização interna do monitor: 0 = ARRI (emulação), 1 = Rec.709 simples. */
    var look = prefs.getInt("look", 0)
    /** Look criativo log->log importado (opcional). */
    var lookName: String? = prefs.getString("lookName", null)
    var migratedArri = prefs.getBoolean("migratedArri", false)
    /** Open gate: grava o sensor inteiro (4:3) em vez do recorte 16:9. */
    var openGate = prefs.getBoolean("openGate", false)
    var symmetry = prefs.getBoolean("symmetry", false)
    /** Modo película (look gravado no arquivo) ou modo log (curva log, LUT opcional). */
    var filmMode = prefs.getBoolean("filmMode", true)
    var filmId: String = prefs.getString("filmId", "k250d") ?: "k250d"
    var filmGrain = prefs.getBoolean("filmGrain", true)
    var filmHalation = prefs.getBoolean("filmHal", true)
    var filmWeave = prefs.getBoolean("filmWeave", true)
    var filmMatte = prefs.getBoolean("filmMatte", true)
    var filmBloom = prefs.getBoolean("filmBloom", true)
    /** Câmera fixa na luz para a qual o negativo foi feito (5500 K ou 3200 K), em vez do branco automático. */
    var filmWb = prefs.getBoolean("filmWb", true)
    /** Filtro 85 na frente da lente (estoques de tungstênio de dia). */
    var filter85 = prefs.getBoolean("filter85", false)

    fun save() {
        prefs.edit()
            .putBoolean("front", front)
            .putInt("height", height)
            .putInt("fps", fps)
            .putString("profileName", profile.name)
            .putInt("bitrate", bitrateMbps)
            .putBoolean("audio", audio)
            .putBoolean("stab", stabilization)
            .putBoolean("sharp", sharpening)
            .putInt("nr", noiseReduction)
            .putInt("antiband", antibanding)
            .putBoolean("lut", lut)
            .putBoolean("zebra", zebra)
            .putInt("zebraLevel", zebraLevel)
            .putBoolean("peaking", peaking)
            .putBoolean("falseColor", falseColor)
            .putBoolean("grid", grid)
            .putInt("frameLine", frameLine)
            .putBoolean("shutterAngle", shutterAngle)
            .putInt("clip", clip)
            .putString("lastClip", lastClip)
            .putBoolean("vertical", vertical)
            .putString("lutName", lutName)
            .putBoolean("lutBurn", lutBurn)
            .putStringSet("folders", HashSet(folders))
            .putString("recordFolder", recordFolder)
            .putInt("look", look)
            .putString("lookName", lookName)
            .putBoolean("migratedArri", migratedArri)
            .putBoolean("openGate", openGate)
            .putBoolean("symmetry", symmetry)
            .putBoolean("filmMode", filmMode)
            .putString("filmId", filmId)
            .putBoolean("filmGrain", filmGrain)
            .putBoolean("filmHal", filmHalation)
            .putBoolean("filmWeave", filmWeave)
            .putBoolean("filmMatte", filmMatte)
            .putBoolean("filmBloom", filmBloom)
            .putBoolean("filmWb", filmWb)
            .putBoolean("filter85", filter85)
            .apply()
    }
}
