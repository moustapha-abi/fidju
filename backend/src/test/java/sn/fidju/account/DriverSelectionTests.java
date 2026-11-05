package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Sélection des comptes chauffeurs de {@link UserDirectory#findDriversByName}. */
class DriverSelectionTests {

    private static final UUID A = UUID.fromString("0190d0a0-0000-7000-8000-00000000e001");
    private static final UUID B = UUID.fromString("0190d0a0-0000-7000-8000-00000000e002");

    @Test
    void allSelectsWithoutIdentifiers() {
        DriverSelection all = DriverSelection.all();
        assertThat(all.mode()).isEqualTo(DriverSelection.Mode.ALL);
        assertThat(all.ids()).isEmpty();
        assertThat(all.selectsNothing()).isFalse();
    }

    @Test
    void onlyAndExceptKeepAnImmutableCopy() {
        Set<UUID> ids = new HashSet<>(List.of(A, B));
        DriverSelection only = DriverSelection.only(ids);
        DriverSelection except = DriverSelection.except(ids);
        ids.clear();
        assertThat(only.ids()).containsExactlyInAnyOrder(A, B);
        assertThat(except.ids()).containsExactlyInAnyOrder(A, B);
        assertThatThrownBy(() -> only.ids().add(A)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void onlyWithoutIdentifierSelectsNothing() {
        assertThat(DriverSelection.only(Set.of()).selectsNothing()).isTrue();
        assertThat(DriverSelection.except(Set.of()).selectsNothing()).isFalse();
        assertThat(DriverSelection.only(Set.of(A)).selectsNothing()).isFalse();
    }

    @Test
    void allRefusesIdentifiers() {
        assertThatThrownBy(() -> new DriverSelection(DriverSelection.Mode.ALL, Set.of(A)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DriverSelection(null, Set.of())).isInstanceOf(NullPointerException.class);
    }
}
