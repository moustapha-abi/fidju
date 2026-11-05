package sn.fidju.fleet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Identifiant de fiche lu dans le client émetteur d'un jeton (ADR 0040, point 3), sans base. */
class TabletDirectoryTests {

    private static final UUID ID = UUID.fromString("0190d0a0-0000-7000-8000-0000000000a1");

    @Test
    void theTabletClientCarriesTheCanonicalIdentifierOfTheRecord() {
        assertThat(TabletDirectory.tabletIdOf("fidju-tablette-" + ID)).contains(ID);
        assertThat(TabletDirectory.tabletIdOf(TabletDirectory.CLIENT_PREFIX + ID)).contains(ID);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
        "fidju-driver-app",
        "fidju-backoffice",
        "fidju-tablette-dev-1",
        "fidju-tablette-",
        "fidju-tablette-0190D0A0-0000-7000-8000-0000000000A1",
        "fidju-tablette-0190d0a0-0000-7000-8000-0000000000a1-2",
        "fidju-tablette-0190d0a0000070008000000000000a1",
        "x-fidju-tablette-0190d0a0-0000-7000-8000-0000000000a1",
        "fidju-tablette-0190d0a0-0000-7000-8000-0000000000a1\n",
        "0190d0a0-0000-7000-8000-0000000000a1"
    })
    void anyOtherClientIdentifiesNoTablet(String clientId) {
        assertThat(TabletDirectory.tabletIdOf(clientId)).isEmpty();
    }

    @Test
    void anIdentityKnowsWhetherTheTabletIsRevoked() {
        Instant at = Instant.parse("2026-11-01T10:00:00Z");
        assertThat(new TabletIdentity(ID, null, null, null).isRevoked()).isFalse();
        assertThat(new TabletIdentity(ID, UUID.randomUUID(), at, at.plusSeconds(60)).isRevoked()).isTrue();
        assertThatThrownBy(() -> new TabletIdentity(ID, UUID.randomUUID(), null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TabletIdentity(null, null, null, null)).isInstanceOf(NullPointerException.class);
    }
}
