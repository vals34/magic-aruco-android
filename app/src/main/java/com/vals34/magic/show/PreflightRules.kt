package com.vals34.magic.show

import com.vals34.magic.data.Grade

/** Gravité d'un point de vérification avant spectacle. */
enum class CheckLevel { OK, WARN, FAIL }

/** Données collectées par l'écran « Vérification avant spectacle ». */
data class PreflightInput(
    val videoReady: Boolean = false,
    val trackReady: Boolean = false,
    val trackQualityOk: Boolean = true,
    /** Note réelle de l'analyse ([Grade]) si disponible ; sinon [trackQualityOk] fait foi. */
    val trackGrade: Grade? = null,
    val freeBytes: Long = 0,
    val batteryPercent: Int = 0,
    val charging: Boolean = false,
    /** true = l'appli est exemptée d'optimisation batterie (rien à signaler) ; false = le système peut la brider. */
    val ignoresBatteryOptimizations: Boolean = false,
    val pinIsDefault: Boolean = true,
    /** Code PIN désactivé dans les réglages : le point code est alors OK (jamais WARN). */
    val pinEnabled: Boolean = true,
    val linkPaired: Boolean = false,
)

/** Un point de vérification tel qu'affiché à l'utilisateur. */
data class PreflightCheck(
    val id: String,
    val title: String,
    val detail: String,
    val level: CheckLevel,
    val action: String? = null,
)

/**
 * Règles pures de l'écran « Vérification avant spectacle » (v0.8). Textes courts,
 * en français, sans jargon. Ordre stable : les bloquants (FAIL) d'abord, puis les
 * avertissements (WARN), puis les points sains (OK).
 */
object PreflightRules {
    private const val KB = 1024L
    private const val MB = KB * KB

    /** En dessous : pas assez de place pour produire le résultat. */
    const val MIN_FREE_BYTES_FAIL = 500 * MB

    /** En dessous : place un peu juste, mais ça peut passer. */
    const val MIN_FREE_BYTES_WARN = 2 * 1024 * MB

    /** Seuils de batterie débranchée. */
    const val BATTERY_FAIL_PERCENT = 20
    const val BATTERY_WARN_PERCENT = 50

    fun evaluate(input: PreflightInput): List<PreflightCheck> {
        val checks = mutableListOf<PreflightCheck>()

        // 1. Vidéo de base (base.mp4)
        checks += if (input.videoReady) {
            PreflightCheck("video", "Vidéo du tour", "La vidéo est importée et prête.", CheckLevel.OK)
        } else {
            PreflightCheck("video", "Vidéo du tour", "Aucune vidéo n'a encore été mise dans le téléphone.", CheckLevel.FAIL, "Importer une vidéo")
        }

        // 2. Analyse (track.bin) et sa qualité (Grade du rapport)
        val grade = input.trackGrade ?: if (input.trackQualityOk) Grade.GREEN else Grade.RED
        checks += when {
            !input.trackReady -> PreflightCheck(
                "track", "Préparation de la vidéo",
                "La vidéo n'a pas encore été préparée : le téléphone doit d'abord la regarder.",
                CheckLevel.FAIL, "Préparer la vidéo",
            )
            grade == Grade.RED -> PreflightCheck(
                "track", "Qualité de la préparation",
                "Les repères de la vidéo sont trop mal détectés pour un tour fiable.",
                CheckLevel.FAIL, "Refaire la préparation",
            )
            grade == Grade.ORANGE -> PreflightCheck(
                "track", "Qualité de la préparation",
                "La préparation est correcte, mais pourrait être meilleure.",
                CheckLevel.WARN, "Refaire la préparation (facultatif)",
            )
            else -> PreflightCheck("track", "Qualité de la préparation", "Tout est bien préparé.", CheckLevel.OK)
        }

        // 3. Espace libre
        checks += when {
            input.freeBytes < MIN_FREE_BYTES_FAIL -> PreflightCheck(
                "storage", "Espace de rangement",
                "Presque plus de place pour enregistrer le résultat.",
                CheckLevel.FAIL, "Libérer de l'espace",
            )
            input.freeBytes < MIN_FREE_BYTES_WARN -> PreflightCheck(
                "storage", "Espace de rangement",
                "Place un peu juste : le tour devrait marcher, mais libérez de la place si possible.",
                CheckLevel.WARN, "Libérer de l'espace",
            )
            else -> PreflightCheck("storage", "Espace de rangement", "Assez de place pour le tour.", CheckLevel.OK)
        }

        // 4. Batterie (non bloquante si le téléphone est branché)
        checks += when {
            input.charging -> PreflightCheck("battery", "Batterie", "Le téléphone est branché : autonomie suffisante.", CheckLevel.OK)
            input.batteryPercent < BATTERY_FAIL_PERCENT -> PreflightCheck(
                "battery", "Batterie",
                "Batterie très faible : le téléphone peut s'éteindre en plein tour.",
                CheckLevel.FAIL, "Brancher le chargeur",
            )
            input.batteryPercent < BATTERY_WARN_PERCENT -> PreflightCheck(
                "battery", "Batterie",
                "Batterie juste : pensez à brancher le téléphone avant de commencer.",
                CheckLevel.WARN, "Brancher le chargeur",
            )
            else -> PreflightCheck("battery", "Batterie", "Batterie suffisante.", CheckLevel.OK)
        }

        // 5. Optimisation batterie : si l'appli n'est PAS exemptée, le système peut la mettre en pause
        checks += if (input.ignoresBatteryOptimizations) {
            PreflightCheck("battery_optim", "Sommeil du téléphone", "Rien à signaler.", CheckLevel.OK)
        } else {
            PreflightCheck(
                "battery_optim", "Sommeil du téléphone",
                "Le téléphone risque de mettre l'application en pause pendant le tour.",
                CheckLevel.WARN, "Ouvrir les réglages batterie",
            )
        }

        // 6. Code PIN encore par défaut (ou désactivé dans les réglages -> OK)
        checks += when {
            !input.pinEnabled -> PreflightCheck("pin", "Code secret", "Le code de la Galerie est désactivé.", CheckLevel.OK)
            input.pinIsDefault -> PreflightCheck(
                "pin", "Code secret",
                "Le code du dossier sécurisé est encore le code par défaut.",
                CheckLevel.WARN, "Changer le code",
            )
            else -> PreflightCheck("pin", "Code secret", "Vous avez votre propre code.", CheckLevel.OK)
        }

        // 7. Liaison avec l'autre téléphone (non bloquante : le SMS reste possible)
        checks += if (input.linkPaired) {
            PreflightCheck("link", "Téléphone assistant", "L'application est reliée à l'autre téléphone.", CheckLevel.OK)
        } else {
            PreflightCheck(
                "link", "Téléphone assistant",
                "Pas de liaison directe : les prédictions pourront quand même arriver par SMS.",
                CheckLevel.WARN, "Relier les deux téléphones",
            )
        }

        // Ordre stable : bloquants d'abord (FAIL), puis avertissements (WARN), puis OK.
        return checks.sortedByDescending { it.level.ordinal }
    }

    /** Le spectacle peut-il démarrer ? (= aucun point bloquant.) */
    fun isShowReady(checks: List<PreflightCheck>): Boolean = checks.none { it.level == CheckLevel.FAIL }
}