/**
 * Module Chauffeurs : services, pointage, remises de caisse.
 *
 * <p>L1-DRV-01, partie 1 : prise et fin de service (routes {@code /api/v1/driver/shifts},
 * {@code /api/v1/driver/shifts/current}, {@code /api/v1/driver/shifts/{shiftId}/close} et {@code /api/v1/shifts}).
 *
 * <p>L1-DRV-01 et L1-TRK-01, fermeture d'un service oublié par le gestionnaire de flotte (route
 * {@code /api/v1/shifts/{shiftId}/close}, {@code closeShiftByManager}, ADR 0021, issue #735) : le chemin de
 * {@code closeShift}, sans la condition de la tablette appelante ; l'auteur de la fermeture est gardé sur le service
 * ({@code Shift.closedByRole}, V56).
 *
 * <p>L1-DRV-01, récapitulatif d'un service (route {@code /api/v1/shifts/{shiftId}/summary}, {@code getShiftSummary},
 * et réponse de {@code closeShift}) : courses lues par la SPI {@link sn.fidju.driver.ShiftRideStatistics}, espèces à
 * remettre égales au montant attendu de la remise de caisse (ADR 0012), paiements mobiles lus par la SPI
 * {@link sn.fidju.driver.ShiftCollections}.
 *
 * <p>L1-DRV-04, partie 1 : planning des services (routes {@code /api/v1/planned-shifts},
 * {@code /api/v1/planned-shifts/{plannedShiftId}}, {@code /api/v1/planned-shifts/{plannedShiftId}/cancel} et
 * {@code /api/v1/driver/planned-shifts}), interne au module ({@code evenements-modules.md}, section 3.3), avec le
 * journal de ses créations, modifications et annulations. Le chauffeur d'un créneau est contrôlé dans l'annuaire du
 * module Comptes (compte chauffeur, sinon {@code 404} ; désactivé, {@code 409 DRIVER_NOT_AVAILABLE}), qui fournit aussi
 * les noms du chauffeur et de l'auteur des vues du back-office (issue #149).
 *
 * <p>Paramètres du module chauffeurs (routes {@code /api/v1/admin/driver/settings}, {@code getDriverSettings} et
 * {@code updateDriverSettings}, tables {@code driver_settings} et {@code driver_settings_changes}, V70), sans valeur par
 * défaut. Leur effet sur le rattachement au planning n'est pas encore codé.
 *
 * <p>L1-DRV-03, alerte d'expiration du permis : API publique {@link sn.fidju.driver.DriverLicenseStatus} (date
 * d'expiration du permis en vigueur, et rien d'autre du dossier) et événement
 * {@link sn.fidju.driver.DriverLicenseExpiryChanged}, publié à l'enregistrement d'un permis, à la saisie ou à la
 * modification du préavis et par la vérification quotidienne ; le module Suivi en tient l'alerte.
 *
 * <p>L1-SAF-02, partie 1 : note moyenne du chauffeur ({@code Driver.averageRating} de {@code listDrivers}, ADR 0033).
 * Le module applique la fenêtre (12 mois glissants), le seuil (5 notes) et l'arrondi entier ({@code DriverRatingRules})
 * au nombre et à la somme des notes que lui rend la SPI {@link sn.fidju.driver.DriverRatingProvider}, implémentée par
 * le module {@code safety}. Fenêtre et seuil : {@code fidju.driver.rating.*} ({@link sn.fidju.driver.DriverRatingPolicy}).
 * Ce calcul est aussi offert au module Courses par l'API publique {@link sn.fidju.driver.DriverRatings#averageAt}, pour la
 * note du chauffeur dans la vue du passager (L1-RID-04, issue #714). Le chauffeur lit la sienne par
 * {@code getMyProfile}, arrêtée au dernier passage de minuit : implémentation de la SPI
 * {@link sn.fidju.account.DriverOwnRatingProvider} du module Comptes.
 *
 * <p>L1-DRV-02, partie 1 : remise de caisse créée par le système à la fermeture du service, dans la transaction de
 * {@code closeShift} et sous le verrou du service, une par service, même sans course payée en espèces (ADR 0012 ; table
 * {@code cash_handovers}, migration V23) ; son identifiant est renvoyé dans {@code ShiftSummary.cashHandoverId}.
 * Lecture et liste des remises (routes {@code /api/v1/cash-handovers} et {@code /api/v1/cash-handovers/{cashHandoverId}}),
 * le chauffeur ne voyant que les siennes.
 *
 * <p>L1-DRV-02, partie 2 : validation par le gestionnaire de flotte (route
 * {@code /api/v1/cash-handovers/{cashHandoverId}/validate}, {@code validateCashHandover}), écart calculé par le serveur,
 * commentaire exigé pour un écart non nul, journal de la validation (table {@code cash_handover_validations}, migration
 * V24) ; API publique {@link sn.fidju.driver.CashHandovers}, appelée par le module Paiement dans la transaction de
 * l'encaissement en espèces : verrou du service et de sa remise, recalcul de la remise tant qu'elle attend sa validation,
 * refus de l'encaissement après validation.
 *
 * <p>L1-DRV-02, partie 4a : véhicule du service dans chaque remise ({@code CashHandover.vehicle}, lu par l'API publique
 * du module Flotte) et encaissements en espèces comptés dans une remise (route
 * {@code /api/v1/cash-handovers/{cashHandoverId}/cash-payments}, {@code listCashHandoverPayments}, réservée au
 * gestionnaire de flotte et à l'administrateur), lus par la SPI {@link sn.fidju.driver.ShiftCollections}.
 *
 * <p>L1-DRV-03, partie 1 : pièces du dossier chauffeur (routes {@code /api/v1/drivers/{driverId}/documents} et
 * {@code /api/v1/drivers/{driverId}/documents/{documentId}}), internes au module : téléversement (qui remplace la pièce
 * en vigueur du même type), liste et consultation ; numéro et fichier chiffrés avant écriture ; journal de chaque accès
 * (tables {@code driver_documents}, {@code driver_document_files}, {@code driver_document_access_traces}, V62).
 *
 * <p>API publique : l'événement {@link sn.fidju.driver.ShiftOpened}, publié à l'ouverture d'un service
 * ({@code docs/conception/evenements-modules.md}, section 3.3) ; la lecture d'un service par son identifiant
 * ({@link sn.fidju.driver.ShiftQueries#findShift}, {@link sn.fidju.driver.ShiftPeriod}), pour le rattachement des
 * positions par le module Suivi (L1-TRK-01) ; le service ouvert d'un chauffeur, verrouillé
 * ({@link sn.fidju.driver.ShiftQueries#lockOpenShiftOfDriver}, {@link sn.fidju.driver.OpenShift}), pour la création
 * d'une course hélée par le module Courses (L1-RID-03) ; la disponibilité des chauffeurs
 * ({@link sn.fidju.driver.DriverAvailability}, {@link sn.fidju.driver.AvailableDriver} : service ouvert, véhicule
 * {@code ACTIVE}, aucune course active), pour l'attribution manuelle (L1-DSP-02) et, plus tard, l'attribution
 * automatique (L1-DSP-01) ; le service ouvert de véhicules et la course active de leur chauffeur
 * ({@link sn.fidju.driver.DriverAvailability#dutyOfVehicles}, {@link sn.fidju.driver.VehicleDuty}), pour la vue « Flotte
 * en direct » du module Suivi (L1-TRK-01, partie 2a) ; la remise de caisse d'un service vue d'un encaissement en espèces
 * ({@link sn.fidju.driver.CashHandovers}), pour le module Paiement (L1-DRV-02, partie 2).
 * Définit la SPI {@link sn.fidju.driver.DriverRideActivity} (course active d'un chauffeur) et la SPI
 * {@link sn.fidju.driver.ShiftRideStatistics} (courses d'un service par origine, annulées et non payées), implémentées
 * par le module Courses, et la SPI {@link sn.fidju.driver.ShiftCollections} (encaissements en espèces d'un service, base
 * de la remise de caisse, et paiements mobiles réussis du service), implémentée par le module Paiement, et la SPI
 * {@link sn.fidju.driver.ShiftWavePayments} (courses du service dont le paiement Wave est en attente, pour le refus
 * {@code 409 WAVE_PAYMENT_PENDING} de {@code closeShift}, issue #583), implémentée par le module Paiement. Implémente les SPI
 * {@link sn.fidju.fleet.VehicleShiftGuard} et {@link sn.fidju.fleet.ShiftOdometerCorrections} du module Flotte, et la
 * SPI {@link sn.fidju.account.AccountDeactivationGuard} du module Comptes (chauffeur en course : refus de sa
 * désactivation, L1-ACC-02). Entités, dépôts, services, contrôleur et corps de requête et de réponse restent en
 * visibilité package.
 *
 * <p>L1-DSP-02, partie 2a : liste des chauffeurs avec leur disponibilité et leur véhicule (route
 * {@code /api/v1/drivers}, {@code listDrivers}), lue dans l'annuaire du module Comptes.
 *
 * <p>L1-FLT-02, partie 5a : les relevés de kilométrage de prise et de fin de service sont enregistrés dans le module
 * Flotte ({@link sn.fidju.fleet.OdometerReadingService#recordShiftReading}), dans la transaction de {@code openShift},
 * de {@code closeShift} et de {@code closeShiftByManager}, et le kilométrage saisi est contrôlé contre le dernier relevé valide du véhicule.
 *
 * <p>Dépend du module Flotte par son API publique ({@link sn.fidju.fleet.FleetService}, {@link sn.fidju.fleet.Vehicle},
 * {@link sn.fidju.fleet.VehicleStatus}, {@link sn.fidju.fleet.VehicleShiftGuard},
 * {@link sn.fidju.fleet.OdometerReadingService}, {@link sn.fidju.fleet.ShiftOdometerCorrections}), du module Comptes par son API
 * publique ({@link sn.fidju.account.UserDirectory}, {@link sn.fidju.account.DirectoryUser},
 * {@link sn.fidju.account.DriverSelection}, {@link sn.fidju.account.AccountDeactivationGuard} ; dépendance prévue par
 * {@code evenements-modules.md}, section 2) et du
 * paquet technique partagé.
 */
@ApplicationModule(displayName = "Chauffeurs", allowedDependencies = {"shared", "fleet", "account"})
package sn.fidju.driver;

import org.springframework.modulith.ApplicationModule;
