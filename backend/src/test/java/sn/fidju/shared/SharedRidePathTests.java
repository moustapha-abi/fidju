package sn.fidju.shared;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Chemins reconnus comme un suivi partagé : écrits exactement ou autrement. */
class SharedRidePathTests {

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/v1/shared-rides/jeton",
        "/api/v1/shared-r%69des/jeton",
        "/%61pi/%76%31/shared%2Drides/jeton",
        "/api/v1/shared-rides;x=1/jeton",
        "/api//v1/shared-rides/jeton",
        "/api/./v1/shared-rides/jeton"
    })
    void theTokenFollowsThePrefixHoweverItIsWritten(String uri) {
        assertThat(uri.substring(SharedRidePath.tokenStart(uri, ""))).isEqualTo("jeton");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        "/",
        "/api/v1/shared-rides",
        "/api/v1/shared-rides/",
        "/api/v1/shared-ridesx/jeton",
        "/api/v1/shared-rides%2Fjeton",
        "/api/v1/shared-r%zzdes/jeton",
        "/api/v1/rides/jeton"
    })
    void otherPathsAreNotRecognised(String uri) {
        assertThat(SharedRidePath.tokenStart(uri, "")).isEqualTo(-1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/coeur/api/v1/shared-rides/jeton"})
    void theContextPathIsSkipped(String uri) {
        assertThat(uri.substring(SharedRidePath.tokenStart(uri, "/coeur"))).isEqualTo("jeton");
    }
}
