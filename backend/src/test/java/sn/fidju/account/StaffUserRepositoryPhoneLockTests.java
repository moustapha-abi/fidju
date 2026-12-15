package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import sn.fidju.shared.PhoneNumber;

/**
 * Verrous de numéros (L1-ACC-01, issue #653), sans base : les verrous sont pris dans l'ordre croissant de leur clé,
 * quel que soit l'ordre demandé, et une seule fois par clé. Deux transactions qui visent les mêmes numéros les prennent
 * donc dans le même ordre et ne s'attendent jamais en cercle (changements croisés A vers B et B vers A, par exemple).
 *
 * <p><strong>Données de test fictives</strong> : numéros inventés.
 */
class StaffUserRepositoryPhoneLockTests {

    private static final PhoneNumber A = PhoneNumber.of("+221770001401");
    private static final PhoneNumber B = PhoneNumber.of("+221770001402");
    private static final PhoneNumber C = PhoneNumber.of("+221770001403");

    private NamedParameterJdbcTemplate jdbc;
    private StaffUserRepository users;

    @BeforeEach
    void repository() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        users = new StaffUserRepository(jdbc);
    }

    @Test
    void locksInAscendingKeyOrderWhateverTheRequestedOrder() {
        users.lockPhoneNumbers(List.of(A, B, C));
        List<Long> forward = lockedKeys();
        clearInvocations(jdbc);

        users.lockPhoneNumbers(List.of(C, A, B));
        List<Long> shuffled = lockedKeys();
        clearInvocations(jdbc);

        users.lockPhoneNumbers(List.of(B, A));
        List<Long> crossed = lockedKeys();

        assertThat(forward).hasSize(3).isSorted();
        assertThat(shuffled).isEqualTo(forward);
        assertThat(crossed).hasSize(2).isSorted();
        assertThat(crossed).containsExactlyInAnyOrder(
                StaffUserRepository.phoneLockKey(A), StaffUserRepository.phoneLockKey(B));
    }

    @Test
    void locksEachKeyOnce() {
        users.lockPhoneNumbers(List.of(A, B, A));

        assertThat(lockedKeys()).hasSize(2).doesNotHaveDuplicates();
    }

    /** Celui de la première connexion d'un passager ({@code lockPhoneNumber}) est le même que celui du personnel. */
    @Test
    void theSingleNumberLockIsTheSameKeyAsTheMultipleNumberLock() {
        users.lockPhoneNumber(A);

        assertThat(lockedKeys()).containsExactly(StaffUserRepository.phoneLockKey(A));
        assertThat(StaffUserRepository.phoneLockKey(A)).isNotEqualTo(StaffUserRepository.DIRECTORY_LOCK_KEY);
    }

    private List<Long> lockedKeys() {
        ArgumentCaptor<SqlParameterSource> parameters = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc, atLeastOnce()).queryForObject(anyString(), parameters.capture(), any(Class.class));
        return parameters.getAllValues().stream().map(source -> (Long) source.getValue("key")).toList();
    }
}
