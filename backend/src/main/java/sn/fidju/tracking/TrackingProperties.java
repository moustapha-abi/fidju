package sn.fidju.tracking;

import java.time.Duration;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Paramètres du module (préfixe {@code fidju.tracking}).
 *
 * @param maxBatchSize nombre maximal de points par lot ({@code maxBatchSize} du contrat). <strong>Aucune valeur par
 *     défaut</strong> : la valeur reste à fixer par le product owner (L1-TRK-01). Absente, le cœur démarre mais tout
 *     envoi de positions échoue en erreur serveur, sans rien écrire ; présente, elle doit être au moins égale à 1, sinon
 *     le cœur ne démarre pas. Seuls le profil {@code dev} et les tests en fixent une, comme valeur d'essai. Elle
 *     deviendra un paramètre d'administration ({@code TrackingSettings}) avec les paramètres de suivi.
 * @param silentTabletThresholdSeconds délai sans position reçue pendant un service au-delà duquel l'alerte « tablette
 *     silencieuse » est créée ({@code TrackingSettings.silentTabletThresholdSeconds} du contrat, L1-TRK-02). <strong>Aucune
 *     valeur par défaut</strong> : la valeur reste à fixer par le product owner (issue #202, question 1). Absent, le
 *     cœur démarre avec un avertissement et aucune alerte « tablette silencieuse » n'est créée ; présent, il doit être au
 *     moins égal à 1, sinon le cœur ne démarre pas. Seuls le profil {@code dev} et les tests en fixent un, comme valeur
 *     d'essai.
 */
@ConfigurationProperties("fidju.tracking")
record TrackingProperties(Integer maxBatchSize, Integer silentTabletThresholdSeconds) {

    static final String MAX_BATCH_SIZE = "fidju.tracking.max-batch-size";
    static final String SILENT_TABLET_THRESHOLD = "fidju.tracking.silent-tablet-threshold-seconds";

    TrackingProperties {
        if (maxBatchSize != null && maxBatchSize < 1) {
            throw new IllegalArgumentException(MAX_BATCH_SIZE + " doit être au moins égal à 1, reçu : " + maxBatchSize);
        }
        if (silentTabletThresholdSeconds != null && silentTabletThresholdSeconds < 1) {
            throw new IllegalArgumentException(
                    SILENT_TABLET_THRESHOLD + " doit être au moins égal à 1, reçu : " + silentTabletThresholdSeconds);
        }
    }

    /** Vrai si la taille maximale d'un lot est configurée. */
    boolean hasMaxBatchSize() {
        return maxBatchSize != null;
    }

    /**
     * Taille maximale d'un lot.
     *
     * @throws IllegalStateException si elle n'est pas configurée (erreur serveur : aucune valeur n'est inventée)
     */
    int requiredMaxBatchSize() {
        if (maxBatchSize == null) {
            throw new IllegalStateException(MAX_BATCH_SIZE + " n'est pas configurée : envoi de positions impossible.");
        }
        return maxBatchSize;
    }

    /** Délai de la tablette silencieuse, vide s'il n'est pas configuré (aucune alerte n'est alors créée). */
    Optional<Duration> silentTabletThreshold() {
        return Optional.ofNullable(silentTabletThresholdSeconds).map(Duration::ofSeconds);
    }
}
