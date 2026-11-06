package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.driver.CashHandoverViews.CashHandover;
import sn.fidju.driver.ShiftCollections.CashCollection;

/**
 * Validation d'une remise de caisse (L1-DRV-02, partie 2) sans base ni contexte Spring : corps
 * {@code CashHandoverValidation}, écart (remis moins attendu), commentaire exigé pour un écart non nul, passage à
 * {@code VALIDATED}, recalcul d'une remise à valider, ligne du journal et masquage du commentaire.
 */
class CashHandoverValidationRulesTests {

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final UUID HANDOVER = UUID.randomUUID();
    private static final UUID SHIFT = UUID.randomUUID();
    private static final UUID DRIVER = UUID.randomUUID();
    private static final UUID MANAGER = UUID.randomUUID();
    private static final Instant CLOSED_AT = Instant.parse("2026-11-05T18:00:00.123Z");
    private static final Instant VALIDATED_AT = Instant.parse("2026-11-05T19:30:00.456Z");
    private static final String COMMENT = "Commentaire fictif de validation 7Q";

    // ---------------------------------------------------------------- corps de la requête

    @Test
    void aWholeAmountAndAnOptionalCommentAreAccepted() {
        CashHandoverRules.Validation validation = CashHandoverRules.validation(NODES.numberNode(900L), COMMENT);
        assertThat(validation.receivedAmountXof()).isEqualTo(900L);
        assertThat(validation.comment()).isEqualTo(COMMENT);

        assertThat(CashHandoverRules.validation(NODES.numberNode(0), null).receivedAmountXof()).isZero();
        assertThat(CashHandoverRules.validation(NODES.numberNode(Long.MAX_VALUE), null).receivedAmountXof())
                .isEqualTo(Long.MAX_VALUE);
    }

    /** Un commentaire vide ou fait d'espaces est tenu pour absent (le contrat ne fixe pas de longueur minimale). */
    @ParameterizedTest
    @ValueSource(strings = {"", " ", "   \t  ", "\n"})
    void aBlankCommentCountsAsNoComment(String blank) {
        assertThat(CashHandoverRules.validation(NODES.numberNode(500), blank).comment()).isNull();
    }

    @Test
    void theCommentKeepsLineBreaksAndIsLimitedTo1000Characters() {
        assertThat(CashHandoverRules.validation(NODES.numberNode(500), "Ligne 1\nLigne 2\r\n\tfin").comment())
                .isEqualTo("Ligne 1\nLigne 2\r\n\tfin");
        String limit = "é".repeat(1000);
        assertThat(CashHandoverRules.validation(NODES.numberNode(500), limit).comment()).isEqualTo(limit);
        // 1000 caractères comptés en points de code : un emoji (deux unités UTF-16) compte pour un.
        String emojis = "😀".repeat(1000);
        assertThat(CashHandoverRules.validation(NODES.numberNode(500), emojis).comment()).isEqualTo(emojis);

        assertRefused(() -> CashHandoverRules.validation(NODES.numberNode(500), "x".repeat(1001)), "comment");
        assertRefused(() -> CashHandoverRules.validation(NODES.numberNode(500), "Texte\u0000nul"), "comment");
        assertRefused(() -> CashHandoverRules.validation(NODES.numberNode(500), "Texte\u001bechappe"), "comment");
    }

    static JsonNode[] invalidAmounts() {
        return new JsonNode[] {
            null,
            NODES.nullNode(),
            NODES.missingNode(),
            NODES.numberNode(-1),
            NODES.numberNode(500.0),
            NODES.numberNode(new BigDecimal("500.5")),
            NODES.textNode("500"),
            NODES.booleanNode(true),
            NODES.numberNode(BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE)),
            NODES.arrayNode(),
            NODES.objectNode()
        };
    }

    @ParameterizedTest
    @MethodSource("invalidAmounts")
    void theReceivedAmountMustBeAWholeNonNegativeJsonInteger(JsonNode amount) {
        assertRefused(() -> CashHandoverRules.validation(amount, COMMENT), "receivedAmountXof");
    }

    // ---------------------------------------------------------------- écart et commentaire

    @ParameterizedTest(name = "remis {0}, attendu {1} : écart {2}")
    @CsvSource({"900, 900, 0", "850, 900, -50", "1000, 900, 100", "0, 900, -900", "0, 0, 0", "500, 0, 500"})
    void theDiscrepancyIsReceivedMinusExpected(long received, long expected, long discrepancy) {
        assertThat(CashHandoverRules.discrepancy(received, expected)).isEqualTo(discrepancy);
    }

    @Test
    void aDiscrepancyNeverOverflowsSilently() {
        assertThatThrownBy(() -> CashHandoverRules.discrepancy(Long.MIN_VALUE, 1L))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void aNonZeroDiscrepancyNeedsAComment() {
        assertThat(CashHandoverRules.commentMissing(-50, null)).isTrue();
        assertThat(CashHandoverRules.commentMissing(100, null)).isTrue();
        assertThat(CashHandoverRules.commentMissing(-50, COMMENT)).isFalse();
        assertThat(CashHandoverRules.commentMissing(0, null)).isFalse();
        assertThat(CashHandoverRules.commentMissing(0, COMMENT)).isFalse();
    }

    // ---------------------------------------------------------------- remise validée

    @Test
    void validatingSetsTheReceivedAmountTheDiscrepancyAndTheValidator() {
        CashHandoverEntity handover = pending(900L);

        handover.validate(850L, COMMENT, MANAGER, "FLEET_MANAGER", VALIDATED_AT);

        assertThat(handover.status()).isEqualTo(CashHandoverStatus.VALIDATED);
        assertThat(handover.isPending()).isFalse();
        assertThat(handover.receivedAmountXof()).isEqualTo(850L);
        assertThat(handover.discrepancyXof()).isEqualTo(-50L);
        assertThat(handover.comment()).isEqualTo(COMMENT);
        assertThat(handover.validatedByUserId()).isEqualTo(MANAGER);
        assertThat(handover.validatedByRole()).isEqualTo("FLEET_MANAGER");
        assertThat(handover.validatedAt()).isEqualTo(VALIDATED_AT);
        // Ni le service, ni le chauffeur, ni les montants calculés, ni l'heure de création ne changent.
        assertThat(handover.shiftId()).isEqualTo(SHIFT);
        assertThat(handover.driverId()).isEqualTo(DRIVER);
        assertThat(handover.expectedAmountXof()).isEqualTo(900L);
        assertThat(handover.declaredAmountXof()).isEqualTo(880L);
        assertThat(handover.createdAt()).isEqualTo(CLOSED_AT);

        CashHandover view =
                CashHandover.of(handover, new ShiftViews.VehicleSummary(UUID.randomUUID(), "ZG-1", null));
        assertThat(view.status()).isEqualTo(CashHandoverStatus.VALIDATED);
        assertThat(view.receivedAmountXof()).isEqualTo(850L);
        assertThat(view.discrepancyXof()).isEqualTo(-50L);
        assertThat(view.validatedBy()).isEqualTo(new CashHandoverViews.Actor(MANAGER, "FLEET_MANAGER"));
        assertThat(view.validatedAt()).isEqualTo(VALIDATED_AT);
        assertThat(view.toString()).doesNotContain(COMMENT);
    }

    @Test
    void aValidatedHandoverIsNeitherValidatedAgainNorRecalculated() {
        CashHandoverEntity handover = pending(900L);
        handover.validate(900L, null, MANAGER, "FLEET_MANAGER", VALIDATED_AT);

        assertThatThrownBy(() -> handover.validate(900L, null, MANAGER, "FLEET_MANAGER", VALIDATED_AT))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> handover.recalculate(new CashCollection(3, 1400L, 1400L)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(handover.expectedAmountXof()).isEqualTo(900L);
        assertThat(handover.discrepancyXof()).isZero();
    }

    @Test
    void aPendingHandoverIsRecalculatedWithTheCashOfTheShift() {
        CashHandoverEntity handover = pending(900L);

        handover.recalculate(new CashCollection(3, 1400L, 1350L));

        assertThat(handover.status()).isEqualTo(CashHandoverStatus.PENDING_VALIDATION);
        assertThat(handover.cashRideCount()).isEqualTo(3);
        assertThat(handover.expectedAmountXof()).isEqualTo(1400L);
        assertThat(handover.declaredAmountXof()).isEqualTo(1350L);
        assertThat(handover.receivedAmountXof()).isNull();
        assertThat(handover.validatedAt()).isNull();
    }

    @Test
    void theJournalEntryCopiesTheValidation() {
        CashHandoverEntity handover = pending(900L);
        assertThatThrownBy(() -> CashHandoverValidationEntity.of(UUID.randomUUID(), handover))
                .isInstanceOf(IllegalStateException.class);

        handover.validate(1000L, COMMENT, MANAGER, "FLEET_MANAGER", VALIDATED_AT);
        UUID id = UUID.randomUUID();
        CashHandoverValidationEntity entry = CashHandoverValidationEntity.of(id, handover);

        assertThat(entry.getId()).isEqualTo(id);
        assertThat(entry.isNew()).isTrue();
        assertThat(entry.toString()).contains(HANDOVER.toString()).doesNotContain(COMMENT);
    }

    @Test
    void theValidationRequestHidesItsComment() {
        assertThat(CashHandoverRules.validation(NODES.numberNode(500), COMMENT).toString())
                .doesNotContain(COMMENT)
                .contains("500");
        assertThat(new CashHandoverController.ValidationRequest(NODES.numberNode(500), COMMENT).toString())
                .doesNotContain(COMMENT);
    }

    // ---------------------------------------------------------------- outils

    /** Remise à valider : deux courses payées en espèces, montant attendu donné, montant déclaré 880. */
    private static CashHandoverEntity pending(long expected) {
        return CashHandoverEntity.pending(HANDOVER, SHIFT, DRIVER, new CashCollection(2, expected, 880L), CLOSED_AT);
    }

    private static void assertRefused(Runnable call, String field) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(DriverException.class, e -> {
                    assertThat(e.code()).isEqualTo(DriverErrorCode.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                });
    }
}
