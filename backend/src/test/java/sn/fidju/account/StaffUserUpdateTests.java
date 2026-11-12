package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.account.StaffUserRepository.StoredUser;
import sn.fidju.account.StaffUserUpdate.Field;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Corps {@code UserUpdate} ({@link StaffUserRules#userUpdate}) et son application à un compte
 * ({@link StaffUserUpdate#applyTo}) : modification partielle, effacement du courriel, rôles remplacés, profil chauffeur,
 * nom d'utilisateur Keycloak, champs changés, empreinte d'idempotence ; sans base.
 *
 * <p><strong>Données de test fictives</strong> : numéros, noms, matricules et permis inventés.
 */
class StaffUserUpdateTests {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UUID ID = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000e801");

    private static final StoredUser DRIVER = new StoredUser(
            ID, PhoneNumber.of("+221770000801"), "chauffeur@fidju.test", "Prénom", "Fictif", Language.FR,
            EnumSet.of(Role.DRIVER), true, Instant.parse("2026-11-01T08:00:00Z"), "FDJ-0801", "ZG-PERMIS-0801");
    private static final StoredUser OPERATOR = new StoredUser(
            ID, PhoneNumber.of("+221770000802"), null, "Autre", "Fictive", null,
            EnumSet.of(Role.OPERATOR), true, Instant.parse("2026-11-01T08:00:00Z"), null, null);

    // ---------------------------------------------------------------- lecture du corps

    @Test
    void onlyThePresentFieldsAreRead() {
        StaffUserUpdate update = parse("{\"firstName\":\"Nouveau\"}");

        assertThat(update.firstName()).isEqualTo("Nouveau");
        assertThat(update.phoneNumber()).isNull();
        assertThat(update.emailPresent()).isFalse();
        assertThat(update.lastName()).isNull();
        assertThat(update.roles()).isNull();
        assertThat(update.driverProfile()).isNull();
    }

    @Test
    void aNullEmailClearsItAndOtherNullFieldsAreRefused() {
        StaffUserUpdate update = parse("{\"email\":null}");
        assertThat(update.emailPresent()).isTrue();
        assertThat(update.email()).isNull();

        for (String field : new String[] {"phoneNumber", "firstName", "lastName", "roles", "driverProfile"}) {
            assertInvalid("{\"" + field + "\":null}", field);
        }
    }

    @Test
    void anEmptyObjectOrSomethingElseThanAnObjectIsRefused() {
        assertInvalid("{}", null);
        assertInvalid("[]", null);
        assertInvalid("\"texte\"", null);
        assertThatThrownBy(() -> StaffUserRules.userUpdate(null)).isInstanceOf(AccountException.class);
    }

    /** Lecture littérale de {@code minProperties} : un champ hors du schéma compte, puis il est ignoré. */
    @Test
    void aFieldOutsideTheSchemaIsIgnored() {
        StaffUserUpdate update = parse("{\"language\":\"wo\"}");

        assertThat(update.applyTo(DRIVER).changed()).isEmpty();
        assertThat(update.applyTo(DRIVER).keycloakChange().isEmpty()).isTrue();
    }

    @Test
    void eachFieldFollowsTheSchema() {
        assertInvalid("{\"phoneNumber\":\"770000801\"}", "phoneNumber");
        assertInvalid("{\"phoneNumber\":221770000801}", "phoneNumber");
        assertInvalid("{\"email\":\"pas-un-courriel\"}", "email");
        assertInvalid("{\"email\":12}", "email");
        assertInvalid("{\"firstName\":\"  \"}", "firstName");
        assertInvalid("{\"firstName\":\"" + "a".repeat(101) + "\"}", "firstName");
        assertInvalid("{\"lastName\":42}", "lastName");
        assertInvalid("{\"roles\":[]}", "roles");
        assertInvalid("{\"roles\":\"ADMIN\"}", "roles");
        assertInvalid("{\"roles\":[\"ADMIN\",\"ADMIN\"]}", "roles[1]");
        assertInvalid("{\"roles\":[\"PASSENGER\"]}", "roles[0]");
        assertInvalid("{\"roles\":[\"TABLET\"]}", "roles[0]");
        assertInvalid("{\"roles\":[3]}", "roles[0]");
        assertInvalid("{\"driverProfile\":\"FDJ-1\"}", "driverProfile");
        assertInvalid("{\"driverProfile\":{\"employeeNumber\":\"FDJ-1\"}}", "driverProfile.licenseNumber");
        assertInvalid("{\"driverProfile\":{\"licenseNumber\":\"ZG-1\"}}", "driverProfile.employeeNumber");
        assertInvalid("{\"driverProfile\":{\"employeeNumber\":\" FDJ-1\",\"licenseNumber\":\"ZG-1\"}}",
                "driverProfile.employeeNumber");
        assertInvalid("{\"driverProfile\":{\"employeeNumber\":\"" + "1".repeat(51) + "\",\"licenseNumber\":\"ZG\"}}",
                "driverProfile.employeeNumber");
        assertInvalid("{\"driverProfile\":{\"employeeNumber\":1,\"licenseNumber\":\"ZG\"}}",
                "driverProfile.employeeNumber");
    }

    @Test
    void validationMessagesNeverRepeatTheValueReceived() {
        assertThatThrownBy(() -> parse("{\"email\":\"secret-fictif@\"}"))
                .isInstanceOfSatisfying(AccountException.class, e ->
                        assertThat(e.getMessage()).doesNotContain("secret-fictif"));
    }

    // ---------------------------------------------------------------- application au compte

    @Test
    void aPartialUpdateChangesOnlyThePresentFields() {
        StaffUserUpdate.Result result = parse("{\"firstName\":\"Nouveau\",\"lastName\":\"Fictif\"}").applyTo(DRIVER);

        assertThat(result.changed()).containsExactly(Field.FIRST_NAME);
        assertThat(result.firstName()).isEqualTo("Nouveau");
        assertThat(result.lastName()).isEqualTo("Fictif");
        assertThat(result.phoneNumber()).isEqualTo(DRIVER.phoneNumber());
        assertThat(result.email()).isEqualTo(DRIVER.email());
        assertThat(result.employeeNumber()).isEqualTo("FDJ-0801");
        assertThat(result.licenseNumber()).isEqualTo("ZG-PERMIS-0801");
        assertThat(result.roles()).containsExactly(Role.DRIVER);
        assertThat(result.rolesAdded()).isEmpty();
        assertThat(result.rolesRemoved()).isEmpty();
        KeycloakAdmin.UserChange change = result.keycloakChange();
        assertThat(change.username()).isNull();
        assertThat(change.firstName()).isEqualTo("Nouveau");
        assertThat(change.lastName()).isNull();
        assertThat(change.emailChanged()).isFalse();
    }

    @Test
    void theEmailIsClearedLocallyAndInKeycloak() {
        StaffUserUpdate.Result result = parse("{\"email\":null}").applyTo(DRIVER);

        assertThat(result.changed()).containsExactly(Field.EMAIL);
        assertThat(result.email()).isNull();
        assertThat(result.keycloakChange().emailChanged()).isTrue();
        assertThat(result.keycloakChange().email()).isNull();
    }

    /** Le matricule est l'identifiant de connexion du chauffeur (ADR 0010) : le changer change son nom d'utilisateur. */
    @Test
    void changingTheEmployeeNumberChangesTheUsername() {
        StaffUserUpdate.Result result =
                parse("{\"driverProfile\":{\"employeeNumber\":\"FDJ-0899\",\"licenseNumber\":\"ZG-PERMIS-0801\"}}")
                        .applyTo(DRIVER);

        assertThat(result.changed()).containsExactly(Field.EMPLOYEE_NUMBER);
        assertThat(result.keycloakChange().username()).isEqualTo("FDJ-0899");
        assertThat(result.username()).isEqualTo("FDJ-0899");
    }

    @Test
    void theLicenseNumberAloneDoesNotTouchKeycloak() {
        StaffUserUpdate.Result result =
                parse("{\"driverProfile\":{\"employeeNumber\":\"FDJ-0801\",\"licenseNumber\":\"ZG-NOUVEAU\"}}")
                        .applyTo(DRIVER);

        assertThat(result.changed()).containsExactly(Field.LICENSE_NUMBER);
        assertThat(result.keycloakChange().isEmpty()).isTrue();
    }

    @Test
    void thePhoneNumberIsTheUsernameOfAnAccountWithoutDriverProfileOnly() {
        StaffUserUpdate.Result operator = parse("{\"phoneNumber\":\"+221770000899\"}").applyTo(OPERATOR);
        assertThat(operator.changed()).containsExactly(Field.PHONE_NUMBER);
        assertThat(operator.keycloakChange().username()).isEqualTo("+221770000899");

        StaffUserUpdate.Result driver = parse("{\"phoneNumber\":\"+221770000899\"}").applyTo(DRIVER);
        assertThat(driver.changed()).containsExactly(Field.PHONE_NUMBER);
        assertThat(driver.keycloakChange().isEmpty()).isTrue();
    }

    @Test
    void theRolesReplaceTheStaffRolesAndKeepTheOthers() {
        StoredUser withPassenger = new StoredUser(
                ID, OPERATOR.phoneNumber(), null, "Autre", "Fictive", null,
                EnumSet.of(Role.PASSENGER, Role.OPERATOR, Role.SUPPORT), true, OPERATOR.createdAt(), null, null);

        StaffUserUpdate.Result result =
                parse("{\"roles\":[\"FLEET_MANAGER\",\"SUPPORT\"]}").applyTo(withPassenger);

        assertThat(result.changed()).containsExactly(Field.ROLES);
        assertThat(result.orderedRoles()).containsExactly(Role.PASSENGER, Role.FLEET_MANAGER, Role.SUPPORT);
        assertThat(result.rolesRemoved()).containsExactly(Role.OPERATOR);
        assertThat(result.rolesAdded()).containsExactly(Role.FLEET_MANAGER);
        assertThat(result.keycloakChange().isEmpty()).isTrue();
    }

    @Test
    void theSameRolesInAnotherOrderChangeNothing() {
        StoredUser twoRoles = new StoredUser(
                ID, OPERATOR.phoneNumber(), null, "Autre", "Fictive", null,
                EnumSet.of(Role.OPERATOR, Role.SUPPORT), true, OPERATOR.createdAt(), null, null);

        StaffUserUpdate.Result result = parse("{\"roles\":[\"SUPPORT\",\"OPERATOR\"]}").applyTo(twoRoles);

        assertThat(result.changed()).isEmpty();
        assertThat(result.rolesAdded()).isEmpty();
        assertThat(result.rolesRemoved()).isEmpty();
    }

    /** Rôle {@code DRIVER} donné à un compte du back-office : profil exigé, puis matricule pour identifiant. */
    @Test
    void addingTheDriverRoleRequiresAProfileWhichBecomesTheUsername() {
        assertThatThrownBy(() -> parse("{\"roles\":[\"OPERATOR\",\"DRIVER\"]}").applyTo(OPERATOR))
                .isInstanceOfSatisfying(AccountException.class, e -> {
                    assertThat(e.code()).isEqualTo(AccountException.Code.DRIVER_PROFILE_REQUIRED);
                    assertThat(e.code().httpStatus()).isEqualTo(422);
                });

        StaffUserUpdate.Result result = parse("{\"roles\":[\"OPERATOR\",\"DRIVER\"],"
                        + "\"driverProfile\":{\"employeeNumber\":\"FDJ-0802\",\"licenseNumber\":\"ZG-0802\"}}")
                .applyTo(OPERATOR);
        assertThat(result.changed()).containsExactly(Field.ROLES, Field.EMPLOYEE_NUMBER, Field.LICENSE_NUMBER);
        assertThat(result.rolesAdded()).containsExactly(Role.DRIVER);
        assertThat(result.keycloakChange().username()).isEqualTo("FDJ-0802");
    }

    @Test
    void aDriverProfileWithoutTheDriverRoleIsRefused() {
        String profile = "\"driverProfile\":{\"employeeNumber\":\"FDJ-0802\",\"licenseNumber\":\"ZG-0802\"}";
        assertThatThrownBy(() -> parse("{" + profile + "}").applyTo(OPERATOR))
                .isInstanceOfSatisfying(AccountException.class, e -> {
                    assertThat(e.code()).isEqualTo(AccountException.Code.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("driverProfile");
                });
        assertThatThrownBy(() -> parse("{\"roles\":[\"OPERATOR\"]," + profile + "}").applyTo(DRIVER))
                .isInstanceOfSatisfying(AccountException.class, e -> assertThat(e.field()).isEqualTo("driverProfile"));
    }

    /**
     * Rôle {@code DRIVER} retiré : le contrat ne modifie que les champs présents, le profil chauffeur (absent du corps)
     * est donc gardé, et avec lui le matricule pour identifiant (question ouverte, {@code backend/README.md}).
     */
    @Test
    void removingTheDriverRoleKeepsTheProfileAndTheUsername() {
        StaffUserUpdate.Result result = parse("{\"roles\":[\"SUPPORT\"]}").applyTo(DRIVER);

        assertThat(result.changed()).containsExactly(Field.ROLES);
        assertThat(result.driver()).isFalse();
        assertThat(result.employeeNumber()).isEqualTo("FDJ-0801");
        assertThat(result.rolesRemoved()).containsExactly(Role.DRIVER);
        assertThat(result.rolesAdded()).containsExactly(Role.SUPPORT);
        assertThat(result.keycloakChange().isEmpty()).isTrue();
    }

    @Test
    void sendingTheCurrentValuesChangesNothing() {
        StaffUserUpdate.Result result = parse("{\"phoneNumber\":\"+221770000801\",\"email\":\"chauffeur@fidju.test\","
                        + "\"firstName\":\"Prénom\",\"lastName\":\"Fictif\",\"roles\":[\"DRIVER\"],"
                        + "\"driverProfile\":{\"employeeNumber\":\"FDJ-0801\",\"licenseNumber\":\"ZG-PERMIS-0801\"}}")
                .applyTo(DRIVER);

        assertThat(result.changed()).isEmpty();
        assertThat(result.keycloakChange().isEmpty()).isTrue();
    }

    // ---------------------------------------------------------------- empreinte et journaux

    @Test
    void theFingerprintTellsAnAbsentEmailFromAClearedOneAndIgnoresTheOrderOfRoles() {
        assertThat(parse("{\"email\":null}").fingerprint())
                .isNotEqualTo(parse("{\"language\":\"fr\"}").fingerprint());
        assertThat(parse("{\"roles\":[\"SUPPORT\",\"OPERATOR\"]}").fingerprint())
                .isEqualTo(parse("{\"roles\":[\"OPERATOR\",\"SUPPORT\"]}").fingerprint());
        assertThat(parse("{\"firstName\":\"A\"}").fingerprint())
                .isNotEqualTo(parse("{\"firstName\":\"B\"}").fingerprint());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"phoneNumber\":\"+221770000899\",\"email\":\"cache@fidju.test\",\"firstName\":\"Cache\","
                + "\"lastName\":\"Masque\",\"driverProfile\":{\"employeeNumber\":\"FDJ-0899\","
                + "\"licenseNumber\":\"ZG-0899\"},\"roles\":[\"DRIVER\"]}"
    })
    void personalDataStaysOutOfToString(String body) {
        StaffUserUpdate update = parse(body);
        StaffUserUpdate.Result result = update.applyTo(DRIVER);

        assertThat(update.toString() + result + result.keycloakChange() + update.driverProfile())
                .doesNotContain("+221770000899", "cache@fidju.test", "Cache", "Masque", "FDJ-0899", "ZG-0899");
    }

    @Test
    void theFieldsAreNamedAsInTheContract() {
        assertThat(Set.of(Field.values()).stream().map(Field::contractName))
                .containsExactlyInAnyOrder("phoneNumber", "email", "firstName", "lastName", "roles",
                        "driverProfile.employeeNumber", "driverProfile.licenseNumber");
    }

    private static StaffUserUpdate parse(String body) {
        return StaffUserRules.userUpdate(read(body));
    }

    private static JsonNode read(String body) {
        try {
            return JSON.readTree(body);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static void assertInvalid(String body, String field) {
        assertThatThrownBy(() -> parse(body))
                .isInstanceOfSatisfying(AccountException.class, e -> {
                    assertThat(e.code()).isEqualTo(AccountException.Code.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo(field);
                });
    }
}
