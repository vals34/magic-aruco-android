package com.vals34.magic.data

/**
 * Politique du code PIN du « Dossier sécurisé » (v0.8). Logique pure, testable hors Android.
 *
 * Cohérente avec [CodeHash] (même fichier SettingsStore.kt) : code par défaut [CodeHash.DEFAULT_CODE],
 * hash SHA-256 salé côté stockage — [PinPolicy] ne fait que valider des formats et gérer la
 * temporisation après plusieurs échecs, sans jamais manipuler le code en clair au-delà de la saisie.
 */
object PinPolicy {
    /** Longueur minimale d'un code (comme [CodeHash.isValid]). */
    const val MIN_LENGTH = 4

    /** Longueur maximale d'un code (comme [CodeHash.isValid]). */
    const val MAX_LENGTH = 8

    /** Nombre d'échecs autorisés avant verrouillage temporaire. */
    const val MAX_ATTEMPTS = 5

    /** Délai de base après le [MAX_ATTEMPTS]ième échec (30 s), doublé à chaque échec suivant. */
    private const val BASE_LOCKOUT_MS = 30_000L

    /** Plafond du verrouillage (5 min). */
    private const val MAX_LOCKOUT_MS = 300_000L

    /**
     * Format valide : uniquement des chiffres ASCII, [MIN_LENGTH] à [MAX_LENGTH] caractères,
     * aucun espace ni caractère invisible. Contrairement à [CodeHash.isValid] (qui tolère les
     * espaces via trim), la saisie du Dossier sécurisé doit être stricte.
     */
    fun isValidFormat(pin: String): Boolean =
        pin.length in MIN_LENGTH..MAX_LENGTH && pin.all { it in '0'..'9' }

    /** Le code est-il encore le code par défaut ? Comparaison stricte, sans trim. */
    fun isDefault(pin: String): Boolean = pin == CodeHash.DEFAULT_CODE

    /**
     * Délai de verrouillage après [failedAttempts] échecs : 0 tant que
     * [MAX_ATTEMPTS] n'est pas atteint, puis 30 s, 60 s, 120 s, 240 s…, plafonné à 5 min.
     */
    fun lockoutMillis(failedAttempts: Int): Long {
        if (failedAttempts < MAX_ATTEMPTS) return 0L
        var delay = BASE_LOCKOUT_MS
        var steps = failedAttempts - MAX_ATTEMPTS
        while (steps > 0 && delay < MAX_LOCKOUT_MS) {
            delay *= 2
            steps--
        }
        return delay.coerceAtMost(MAX_LOCKOUT_MS)
    }

    /** Essais restants avant verrouillage : jamais négatif, jamais au-delà de [MAX_ATTEMPTS]. */
    fun remainingAttempts(failedAttempts: Int): Int =
        (MAX_ATTEMPTS - failedAttempts.coerceAtLeast(0)).coerceAtLeast(0)
}