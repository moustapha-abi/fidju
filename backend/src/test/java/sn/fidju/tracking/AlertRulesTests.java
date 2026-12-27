package sn.fidju.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.account.Role;
import sn.fidju.shared.GeoPoint;
import sn.fidju.tracking.AlertRepository.StoredAlert;
import sn.fidju.tracking.VehicleLiveStatus.DriverView;
import sn.fidju.tracking.VehicleLiveStatus.VehicleView;

/**
 * Règles des alertes, sans base : délai de la tablette silencieuse aux bornes, types visibles par rôle, taille de page,
 * curseur, et {@code toString()} sans nom, coordonnée ni commentaire.
 */
class AlertRulesTests {

    private static final Instant STARTED = Instant.parse("2026-11-06T08:00:00Z");
    private static final Duration THRESHOLD = Duration.ofSeconds(120);

    // ---------------------------------------------------------------- tablette silencieuse

    @Test
    void theReferenceIsTheLastReceptionOrElseTheShiftOpening() {
        Instant received = STARTED.plusSeconds(600);

        assertThat(SilentTabletAlerts.reference(STARTED, received)).isEqualTo(received);
        assertThat(SilentTabletAlerts.reference(STARTED, null)).isEqualTo(STARTED);
    }

    @Test
    void theTabletIsSilentOnlyStrictlyAfterTheThreshold() {
        assertThat(SilentTabletAlerts.isSilent(STARTED.plusSeconds(119), THRESHOLD, STARTED)).isFalse();
        assertThat(SilentTabletAlerts.isSilent(STARTED.plusSeconds(120), THRESHOLD, STARTED)).isFalse();
        assertThat(SilentTabletAlerts.isSilent(STARTED.plusMillis(120_001), THRESHOLD, STARTED)).isTrue();
        assertThat(SilentTabletAlerts.isSilent(STARTED.plusSeconds(3600), THRESHOLD, STARTED)).isTrue();
    }

    @Test
    void aThresholdOfOneSecondIsHonoured() {
        Duration one = Duration.ofSeconds(1);

        assertThat(SilentTabletAlerts.isSilent(STARTED.plusSeconds(1), one, STARTED)).isFalse();
        assertThat(SilentTabletAlerts.isSilent(STARTED.plusMillis(1001), one, STARTED)).isTrue();
    }

    // ---------------------------------------------------------------- visibilité par rôle

    @Test
    void operatorAndSupportDoNotSeeTheRestrictedTypes() {
        Set<AlertType> common = EnumSet.of(
                AlertType.TABLET_SILENT, AlertType.OUT_OF_ZONE, AlertType.SAFETY, AlertType.MAINTENANCE_DUE,
                AlertType.HELD_SAFETY_ALERT);

        assertThat(AlertVisibility.visibleTypes(Set.of(Role.OPERATOR))).isEqualTo(common);
        assertThat(AlertVisibility.visibleTypes(Set.of(Role.SUPPORT))).isEqualTo(common);
    }

    @Test
    void adminSeesTheDriverLicenceButNotTheDriverActivity() {
        assertThat(AlertVisibility.visibleTypes(Set.of(Role.ADMIN)))
                .contains(AlertType.TABLET_SILENT, AlertType.DRIVER_LICENSE_EXPIRING)
                .doesNotContain(
                        AlertType.OFF_DUTY_MOVEMENT, AlertType.OFF_SCHEDULE_SHIFT, AlertType.HELD_DRIVER_ACTIONS);
    }

    @Test
    void theFleetManagerSeesEveryType() {
        assertThat(AlertVisibility.visibleTypes(Set.of(Role.FLEET_MANAGER)))
                .containsExactlyInAnyOrder(AlertType.values());
    }

    @Test
    void rolesOutsideTheBackOfficeSeeNothing() {
        assertThat(AlertVisibility.visibleTypes(Set.of(Role.DRIVER, Role.PASSENGER, Role.TABLET))).isEmpty();
        assertThat(AlertVisibility.visibleTypes(Set.of())).isEmpty();
    }

    @Test
    void severalRolesSeeTheUnion() {
        assertThat(AlertVisibility.visibleTypes(Set.of(Role.OPERATOR, Role.ADMIN)))
                .contains(AlertType.TABLET_SILENT, AlertType.DRIVER_LICENSE_EXPIRING)
                .doesNotContain(AlertType.OFF_DUTY_MOVEMENT);
    }

    // ---------------------------------------------------------------- pagination

    @Test
    void thePageSizeDefaultsToTwentyAndStaysWithinTheContract() {
        assertThat(AlertService.pageSize(null)).isEqualTo(20);
        assertThat(AlertService.pageSize(1)).isEqualTo(1);
        assertThat(AlertService.pageSize(100)).isEqualTo(100);
        assertThatThrownBy(() -> AlertService.pageSize(0)).isInstanceOf(AlertException.class);
        assertThatThrownBy(() -> AlertService.pageSize(101)).isInstanceOf(AlertException.class);
    }

    @Test
    void theCursorCarriesTheSortKey() {
        UUID id = UUID.fromString("0190d0a0-0000-7000-8000-00000000c001");
        Instant createdAt = Instant.parse("2026-11-06T09:15:30.123Z");

        assertThat(AlertCursor.read(AlertCursor.of(createdAt, id))).isEqualTo(new AlertCursor.Key(createdAt, id));
        assertThat(AlertCursor.read(null)).isNull();
        assertThat(AlertCursor.read("")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"%%", "YTE6", "cjE6MDE5MGQwYTAtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDBjMDAxOjIwMjYtMTEtMDZUMDk6MTU6MzBa"})
    void anUnreadableOrForeignCursorIsRefused(String cursor) {
        // "YTE6" : « a1: » sans clé ; le dernier : un curseur de la liste des courses (« r1: »).
        assertThatThrownBy(() -> AlertCursor.read(cursor))
                .isInstanceOfSatisfying(AlertException.class, e -> {
                    assertThat(e.code()).isEqualTo(AlertException.Code.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("cursor");
                });
        assertThatThrownBy(() -> AlertCursor.read("a".repeat(AlertCursor.MAX_LENGTH + 1)))
                .isInstanceOf(AlertException.class);
    }

    // ---------------------------------------------------------------- données personnelles

    @Test
    void noNameCoordinateNorCommentInToString() {
        UUID id = UUID.fromString("0190d0a0-0000-7000-8000-00000000c002");
        StoredAlert stored = new StoredAlert(
                id,
                AlertType.TABLET_SILENT,
                AlertStatus.ACKNOWLEDGED,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                new GeoPoint(12.5678901, -16.2345678),
                STARTED,
                STARTED,
                STARTED.plusSeconds(60),
                UUID.randomUUID(),
                "OPERATOR",
                "Appel à Awa Diop sans réponse",
                null,
                null);
        Alert alert = AlertViews.view(
                stored,
                new VehicleView(stored.vehicleId(), "ZG-RULE-1", "T9"),
                new DriverView(stored.driverId(), "Awa", "Diop"),
                "Vidange");

        for (Object value : java.util.List.of(stored, alert, new Alert.Page(java.util.List.of(alert), null))) {
            assertThat(value.toString()).doesNotContain("Awa", "Diop", "5678901", "2345678", "Appel");
        }
        assertThat(alert.toString()).contains(id.toString(), "TABLET_SILENT", "ACKNOWLEDGED");
        assertThat(alert.acknowledgedBy()).isEqualTo(new Alert.ActorView(stored.acknowledgedById(), "OPERATOR", null));
        assertThat(alert.position()).isEqualTo(new GeoPoint(12.5678901, -16.2345678));
        // Une alerte sans plan ne porte jamais de nature d'entretien, même si un libellé est passé.
        assertThat(alert.maintenancePlanLabel()).isNull();
    }

    @Test
    void aMaintenanceDueAlertCarriesTheCurrentLabelOfItsPlanButNotInToString() {
        UUID planId = UUID.fromString("0190d0a0-0000-7000-8000-00000000c401");
        StoredAlert stored = new StoredAlert(
                UUID.fromString("0190d0a0-0000-7000-8000-00000000c003"),
                AlertType.MAINTENANCE_DUE,
                AlertStatus.OPEN,
                UUID.randomUUID(),
                null,
                null,
                null,
                null,
                null,
                STARTED,
                null,
                null,
                null,
                null,
                null,
                new AlertRepository.MaintenanceDue(planId, 5_000L, null, null));
        Alert alert = AlertViews.view(stored, null, null, "Révision freins");

        assertThat(alert.maintenancePlanId()).isEqualTo(planId);
        assertThat(alert.maintenancePlanLabel()).isEqualTo("Révision freins");
        assertThat(alert.dueOdometerKm()).isEqualTo(5_000L);
        // Journal : jamais la nature de l'entretien, valeur saisie.
        assertThat(alert.toString()).doesNotContain("Révision");
    }

    // ---------------------------------------------------------------- accusé de réception

    @Test
    void theAcknowledgerRoleFollowsTheTypeRestrictions() {
        for (AlertType common : EnumSet.of(
                AlertType.TABLET_SILENT, AlertType.OUT_OF_ZONE, AlertType.SAFETY, AlertType.MAINTENANCE_DUE,
                AlertType.HELD_SAFETY_ALERT)) {
            assertThat(AlertVisibility.acknowledgerRole(common, Set.of(Role.OPERATOR))).contains(Role.OPERATOR);
            assertThat(AlertVisibility.acknowledgerRole(common, Set.of(Role.FLEET_MANAGER)))
                    .contains(Role.FLEET_MANAGER);
            assertThat(AlertVisibility.acknowledgerRole(common, Set.of(Role.ADMIN))).contains(Role.ADMIN);
            // SUPPORT lit les alertes mais ne les accuse pas.
            assertThat(AlertVisibility.acknowledgerRole(common, Set.of(Role.SUPPORT))).isEmpty();
            assertThat(AlertVisibility.acknowledgerRole(common, Set.of(Role.DRIVER, Role.PASSENGER, Role.TABLET)))
                    .isEmpty();
        }

        AlertType licence = AlertType.DRIVER_LICENSE_EXPIRING;
        assertThat(AlertVisibility.acknowledgerRole(licence, Set.of(Role.OPERATOR, Role.SUPPORT))).isEmpty();
        assertThat(AlertVisibility.acknowledgerRole(licence, Set.of(Role.FLEET_MANAGER))).contains(Role.FLEET_MANAGER);
        assertThat(AlertVisibility.acknowledgerRole(licence, Set.of(Role.ADMIN))).contains(Role.ADMIN);

        for (AlertType activity : EnumSet.of(
                AlertType.OFF_DUTY_MOVEMENT, AlertType.OFF_SCHEDULE_SHIFT, AlertType.HELD_DRIVER_ACTIONS)) {
            assertThat(AlertVisibility.acknowledgerRole(activity, Set.of(Role.OPERATOR, Role.ADMIN))).isEmpty();
            assertThat(AlertVisibility.acknowledgerRole(activity, Set.of(Role.FLEET_MANAGER)))
                    .contains(Role.FLEET_MANAGER);
            // Plusieurs rôles : le rôle retenu est celui qui autorise l'accusé.
            assertThat(AlertVisibility.acknowledgerRole(activity, Set.of(Role.ADMIN, Role.FLEET_MANAGER)))
                    .contains(Role.FLEET_MANAGER);
        }
        // Plusieurs rôles admis : ADMIN, puis FLEET_MANAGER, puis OPERATOR.
        assertThat(AlertVisibility.acknowledgerRole(
                        AlertType.TABLET_SILENT, Set.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.ADMIN)))
                .contains(Role.ADMIN);
        assertThat(AlertVisibility.acknowledgerRole(AlertType.TABLET_SILENT, Set.of(Role.OPERATOR, Role.FLEET_MANAGER)))
                .contains(Role.FLEET_MANAGER);
    }

    @Test
    void anAcknowledgerCanAlwaysSeeTheAlert() {
        for (AlertType type : AlertType.values()) {
            for (Role role : Role.values()) {
                if (AlertVisibility.acknowledgerRole(type, Set.of(role)).isPresent()) {
                    assertThat(AlertVisibility.isVisible(type, Set.of(role))).as("%s en %s", type, role).isTrue();
                }
            }
        }
    }

    @Test
    void theAcknowledgementCommentIsCheckedAndHidden() {
        assertThat(AlertAcknowledgement.of(null).comment()).isNull();
        assertThat(AlertAcknowledgement.of("").comment()).isNull();
        assertThat(AlertAcknowledgement.of(" \n\t ").comment()).isNull();
        assertThat(AlertAcknowledgement.of("Ligne 1\nLigne 2\tfin").comment()).isEqualTo("Ligne 1\nLigne 2\tfin");

        String longest = "x".repeat(999) + "🛺";
        assertThat(AlertAcknowledgement.of(longest).comment()).isEqualTo(longest);
        assertThatThrownBy(() -> AlertAcknowledgement.of("x".repeat(1001)))
                .isInstanceOfSatisfying(AlertException.class, e -> {
                    assertThat(e.code()).isEqualTo(AlertException.Code.VALIDATION_ERROR);
                    assertThat(e.field()).isEqualTo("comment");
                    assertThat(e.getMessage()).doesNotContain("xxx");
                });
        assertThatThrownBy(() -> AlertAcknowledgement.of("bip\u0007"))
                .isInstanceOfSatisfying(AlertException.class, e -> assertThat(e.field()).isEqualTo("comment"));

        AlertAcknowledgement secret = AlertAcknowledgement.of("Numéro du chauffeur : 77 000 00 00");
        assertThat(secret.toString()).doesNotContain("77 000").contains("masqué");
        // L'empreinte distingue deux commentaires, et un commentaire de son absence.
        assertThat(secret.fingerprint()).isNotEqualTo(AlertAcknowledgement.of("autre").fingerprint());
        assertThat(AlertAcknowledgement.NONE.fingerprint()).isNotEqualTo(AlertAcknowledgement.of("-").fingerprint());
        assertThat(new AlertController.AcknowledgementRequest("Numéro 77 000").toString()).doesNotContain("77 000");
    }

    @Test
    void aResolvedAlertIsRefusedWithItsOwnDetail() {
        assertThat(AlertException.alreadyAcknowledged(AlertStatus.ACKNOWLEDGED).getMessage())
                .isEqualTo(AlertException.ALREADY_ACKNOWLEDGED);
        AlertException resolved = AlertException.alreadyAcknowledged(AlertStatus.RESOLVED);
        assertThat(resolved.code()).isEqualTo(AlertException.Code.ALERT_ALREADY_ACKNOWLEDGED);
        assertThat(resolved.code().httpStatus()).isEqualTo(409);
        assertThat(resolved.getMessage()).isEqualTo(AlertException.ALREADY_RESOLVED);
    }
}
