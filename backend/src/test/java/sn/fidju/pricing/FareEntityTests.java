package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.Column;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Version du tarif, sans base : création, clôture, dates d'effet strictement croissantes, montants entiers. */
class FareEntityTests {

    private static final UUID ID = UUID.fromString("0190d0a0-0000-7000-8000-000000000001");
    private static final UUID ADMIN = UUID.fromString("0190d0a0-0000-7000-8000-0000000000ad");
    private static final Instant FROM = Instant.parse("2026-11-01T08:00:00.000Z");

    @Test
    void newVersionIsInForceInXofAndAuthoredByTheAdministrator() {
        FareRecord record = FareEntity.create(ID, 600, FROM, ADMIN).toRecord();

        assertThat(record).isEqualTo(
                new FareRecord(ID, 600, "XOF", FROM, null, new FareRecord.Author(ADMIN, "ADMIN", null)));
        assertThat(record.toFare()).isEqualTo(new FareRecord.Fare(ID, 600, "XOF", FROM));
        assertThat(FareEntity.create(ID, 600, FROM, ADMIN).toCurrentFare()).isEqualTo(new CurrentFare(ID, 600));
    }

    @Test
    void priceBelowOneIsRefused() {
        assertThatThrownBy(() -> FareEntity.create(ID, 0, FROM, ADMIN)).isInstanceOf(PricingException.class);
        assertThatThrownBy(() -> new CurrentFare(ID, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aVersionWithoutAdministratorIsRefused() {
        assertThatThrownBy(() -> FareEntity.create(ID, 600, FROM, null)).isInstanceOf(NullPointerException.class);
    }

    /**
     * Hibernate n'écrit que la fin de validité : c'est la seule colonne sur laquelle le rôle d'exécution a le droit
     * {@code UPDATE}, et la seule que le déclencheur {@code fares_history_guard} laisse modifier (C78).
     */
    @Test
    void onlyTheEndOfValidityIsUpdatable() {
        List<String> updatable = Arrays.stream(FareEntity.class.getDeclaredFields())
                .map(field -> field.getAnnotation(Column.class))
                .filter(column -> column != null && column.updatable())
                .map(Column::name)
                .toList();

        assertThat(updatable).containsExactly("effective_until");
    }

    @Test
    void nextVersionStartsNowOrOneMillisecondAfterTheCurrentOne() {
        FareEntity current = FareEntity.create(ID, 600, FROM, ADMIN);

        assertThat(current.nextEffectiveFrom(FROM.plusSeconds(60))).isEqualTo(FROM.plusSeconds(60));
        // Même milliseconde, ou horloge en retard : une milliseconde après la date d'effet en vigueur.
        assertThat(current.nextEffectiveFrom(FROM)).isEqualTo(FROM.plusMillis(1));
        assertThat(current.nextEffectiveFrom(FROM.minusSeconds(5))).isEqualTo(FROM.plusMillis(1));
    }

    @Test
    void closingEndsTheVersionAfterItsEffectiveDateAndOnlyOnce() {
        FareEntity current = FareEntity.create(ID, 600, FROM, ADMIN);

        assertThatThrownBy(() -> current.closeAt(FROM)).isInstanceOf(IllegalArgumentException.class);
        current.closeAt(FROM.plusMillis(1));
        assertThat(current.effectiveUntil()).isEqualTo(FROM.plusMillis(1));
        assertThatThrownBy(() -> current.closeAt(FROM.plusSeconds(1))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void amountsAreWholeNumbersNeverFloatingPoint() {
        List<Class<? extends Record>> types = List.of(CurrentFare.class, FareRecord.class, FareRecord.Fare.class);
        for (Class<? extends Record> type : types) {
            RecordComponent price = Arrays.stream(type.getRecordComponents())
                    .filter(component -> component.getName().equals("priceXof"))
                    .findFirst()
                    .orElseThrow();
            assertThat(price.getType()).as(type.getSimpleName()).isEqualTo(long.class);
        }
    }
}
