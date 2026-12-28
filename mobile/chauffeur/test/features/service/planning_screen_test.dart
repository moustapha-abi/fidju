import 'dart:async';

import 'package:chauffeur/features/service/planning/planning_controller.dart';
import 'package:chauffeur/features/service/planning/planning_format.dart';
import 'package:chauffeur/features/service/planning/planning_models.dart';
import 'package:chauffeur/features/service/service_controller.dart';
import 'package:chauffeur/features/service/service_screen.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/offline_strip.dart';
import 'package:chauffeur/features/service/widgets/planning_section.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import 'service_fakes.dart';

void main() {
  setUpAll(DakarTime.ensureInitialized);

  final AppLocalizations fr = frTexts();

  Finder button(String label) => find.widgetWithText(ServiceButton, label);
  Finder inDialog(String label) => find.descendant(of: find.byType(Dialog), matching: button(label));

  /// Texte du créneau « 07:00 – 15:00 » avec espaces insécables.
  const String hours = '07:00\u00a0–\u00a015:00';

  /// Fond de la ligne qui porte [text] (la ligne est le premier `Container` ancêtre à décoration).
  Color? tileColor(WidgetTester tester, Finder row) {
    final Finder box = find.ancestor(of: row, matching: find.byType(Container)).first;
    final Container container = tester.widget<Container>(box);
    return (container.decoration as BoxDecoration?)?.color;
  }

  group('planning sur l\'accueil hors service', () {
    testWidgets('nominal : titre, une ligne par créneau avec jour, heures de Dakar et tricycle', (tester) async {
      await pumpService(tester, FakeShiftGateway(), planning: FakePlanningGateway(shifts: demoPlanning()));

      expect(find.text(fr.planningTitle), findsOneWidget);
      expect(find.text(fr.planningToday), findsOneWidget);
      expect(find.text(fr.planningTomorrow), findsOneWidget);
      expect(find.text(hours), findsNWidgets(2));
      // En-tête du service et une ligne par créneau.
      expect(find.text('Tricycle 02'), findsNWidgets(3));
      expect(find.byType(PlanningTile), findsNWidgets(2));
      // Rien d'inventé : pas de ligne « Repos », pas de mention de version ancienne.
      expect(find.text('Repos'), findsNothing);
      expect(find.textContaining('Dernière version'), findsNothing);
      expect(find.text(fr.planningRefresh), findsNothing);
    });

    testWidgets('le créneau du jour est mis en avant (jaune clair), les autres restent gris', (tester) async {
      await pumpService(tester, FakeShiftGateway(), planning: FakePlanningGateway(shifts: demoPlanning()));

      expect(tileColor(tester, find.text(fr.planningToday)), FidjuColors.yellowLight);
      expect(tileColor(tester, find.text(fr.planningTomorrow)), FidjuColors.gray50);
    });

    testWidgets('un jour plus lointain porte le jour de la semaine et la date', (tester) async {
      await pumpService(
        tester,
        FakeShiftGateway(),
        planning: FakePlanningGateway(
          shifts: <PlannedShift>[
            demoPlannedShift(startsAt: DateTime.utc(2026, 12, 8, 7), endsAt: DateTime.utc(2026, 12, 8, 15)),
          ],
        ),
      );

      expect(find.text('Mardi 8 décembre'), findsOneWidget);
      expect(find.text(fr.planningToday), findsNothing);
    });

    testWidgets('un tricycle sans numéro de parc est nommé par son immatriculation', (tester) async {
      await pumpService(
        tester,
        FakeShiftGateway(),
        planning: FakePlanningGateway(
          shifts: <PlannedShift>[
            demoPlannedShift(
              startsAt: DateTime.utc(2026, 12, 5, 7),
              endsAt: DateTime.utc(2026, 12, 5, 15),
              vehicle: const VehicleInfo(plateNumber: 'DEMO-ZG-09'),
            ),
          ],
        ),
      );

      expect(find.text('DEMO-ZG-09'), findsOneWidget);
    });

    testWidgets('« Prendre mon service » garde son action : le contrôle avant service s\'ouvre', (tester) async {
      await pumpService(tester, FakeShiftGateway(), planning: FakePlanningGateway(shifts: demoPlanning()));

      expect(tester.getSize(button(fr.serviceStart)).height, greaterThanOrEqualTo(72));
      await tester.tap(button(fr.serviceStart));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceChecklistTitle), findsOneWidget);
    });

    testWidgets('« Prendre mon service » reste inactif sans véhicule, planning ou non', (tester) async {
      await pumpService(
        tester,
        FakeShiftGateway(context: const ServiceContext(tablet: TabletInfo(lastOdometerKm: demoLastKm))),
        planning: FakePlanningGateway(shifts: demoPlanning()),
      );

      final TextButton start = tester.widget<TextButton>(
        find.descendant(of: button(fr.serviceStart), matching: find.byType(TextButton)),
      );
      expect(start.onPressed, isNull);
      expect(find.text(fr.serviceStartDisabledNoVehicle), findsOneWidget);
    });

    testWidgets('aucun créneau reçu (lecture réussie) : le dit, sans parler d\'échec', (tester) async {
      await pumpService(tester, FakeShiftGateway(), planning: FakePlanningGateway());

      expect(find.text(fr.planningEmpty), findsOneWidget);
      expect(find.text(fr.planningUnavailable), findsNothing);
      expect(find.textContaining('Dernière version'), findsNothing);
      expect(find.text(fr.planningRefresh), findsNothing);
    });

    testWidgets('lecture en cours sans version : message de lecture, ni liste ni « aucun créneau »', (tester) async {
      await pumpService(
        tester,
        FakeShiftGateway(),
        planning: FakePlanningGateway(shifts: demoPlanning())..gate = Completer<void>(),
        settle: false,
      );
      // Le service se lit d'abord ; la lecture du planning, retenue par le signal, reste en cours.
      for (int i = 0; i < 5; i++) {
        await tester.pump(const Duration(milliseconds: 50));
      }

      expect(find.text(fr.planningLoading), findsOneWidget);
      expect(find.byType(PlanningTile), findsNothing);
      expect(find.text(fr.planningEmpty), findsNothing);
    });

    testWidgets('lecture en échec sans aucune version : état honnête, jamais « aucun créneau »', (tester) async {
      final FakePlanningGateway planning = FakePlanningGateway()
        ..loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await pumpService(tester, FakeShiftGateway(), planning: planning);

      expect(find.text(fr.planningUnavailable), findsOneWidget);
      expect(find.text(fr.planningEmpty), findsNothing);
      expect(find.byType(PlanningTile), findsNothing);
      expect(find.textContaining('Dernière version'), findsNothing);
      expect(tester.getSize(button(fr.planningRefresh)).height, greaterThanOrEqualTo(64));
      // Le chauffeur peut quand même prendre son service.
      expect(button(fr.serviceStart), findsOneWidget);

      planning
        ..loadError = null
        ..shifts = demoPlanning();
      await tester.ensureVisible(button(fr.planningRefresh));
      await tester.tap(button(fr.planningRefresh));
      await tester.pumpAndSettle();

      expect(find.text(fr.planningUnavailable), findsNothing);
      expect(find.byType(PlanningTile), findsNWidgets(2));
    });

    testWidgets('sans réseau avec une version reçue : la liste et « Dernière version reçue le JJ/MM à HH:MM. »', (
      tester,
    ) async {
      final FakePlanningGateway planning = FakePlanningGateway(shifts: demoPlanning());
      final ProviderContainer container = await pumpService(
        tester,
        FakeShiftGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
        planning: planning,
      );
      expect(find.byType(OfflineStrip), findsOneWidget);

      planning.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      await container.read(planningControllerProvider.notifier).refresh();
      await tester.pumpAndSettle();

      // Même version, heure de réception de la première lecture (07:04 à Dakar).
      expect(find.text('Dernière version reçue le 05/12 à 07:04.'), findsOneWidget);
      expect(find.byType(PlanningTile), findsNWidgets(2));
      expect(find.text(fr.planningToday), findsOneWidget);
      expect(find.text(fr.planningUnavailable), findsNothing);
      // « Votre service » : « Actualiser » suffit, pas de second bouton.
      expect(find.text(fr.planningRefresh), findsNothing);
      expect(button(fr.serviceRefresh), findsOneWidget);
    });

    testWidgets('« Votre service » sans aucune version : le message reste, sans « Actualiser le planning »', (
      tester,
    ) async {
      await pumpService(
        tester,
        FakeShiftGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
        planning: FakePlanningGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      );

      expect(find.text(fr.serviceUnreadTitle), findsOneWidget);
      expect(find.text(fr.planningUnavailable), findsOneWidget);
      expect(find.text(fr.planningEmpty), findsNothing);
      expect(find.text(fr.planningRefresh), findsNothing);
      expect(button(fr.serviceRefresh), findsOneWidget);
    });

    testWidgets('réseau perdu sur l\'accueil : date et « Actualiser le planning », retirés après relecture', (
      tester,
    ) async {
      final FakeNetworkStatus network = FakeNetworkStatus();
      final FakePlanningGateway planning = FakePlanningGateway(shifts: demoPlanning());
      await pumpService(tester, FakeShiftGateway(), planning: planning, network: network);
      expect(find.textContaining('Dernière version'), findsNothing);

      network
        ..online = false
        ..changes.add(false);
      await tester.pumpAndSettle();

      expect(find.text('Dernière version reçue le 05/12 à 07:04.'), findsOneWidget);
      expect(button(fr.planningRefresh), findsOneWidget);
      expect(find.byType(PlanningTile), findsNWidgets(2));

      network
        ..online = true
        ..changes.add(true);
      await tester.pumpAndSettle();

      expect(planning.loadCount, 2);
      expect(find.textContaining('Dernière version'), findsNothing);
      expect(find.text(fr.planningRefresh), findsNothing);
    });

    testWidgets('texte agrandi à 200 % : aucune erreur d\'affichage, le bouton principal reste atteignable', (
      tester,
    ) async {
      await pumpService(
        tester,
        FakeShiftGateway(),
        planning: FakePlanningGateway(shifts: demoPlanning()),
        textScale: 2.0,
      );

      expect(tester.takeException(), isNull);
      expect(button(fr.serviceStart), findsOneWidget);
    });
  });

  group('retour sur l\'accueil', () {
    testWidgets('revenir sur l\'accueil relance une lecture ; en échec, la version reçue reste avec sa date', (
      tester,
    ) async {
      final FakePlanningGateway planning = FakePlanningGateway(shifts: demoPlanning());
      final ProviderContainer container = await pumpService(tester, FakeShiftGateway(), planning: planning);
      expect(planning.loadCount, 1);

      // Le chauffeur quitte l'accueil (contrôle avant service), puis y revient.
      await tester.tap(button(fr.serviceStart));
      await tester.pumpAndSettle();
      expect(find.byType(PlanningSection), findsNothing);
      planning.loadError = const NetworkUnavailable(NetworkFailure.unreachable);
      container.read(serviceControllerProvider.notifier).cancelOpening();
      await tester.pumpAndSettle();

      expect(planning.loadCount, 2);
      expect(find.byType(PlanningTile), findsNWidgets(2));
      expect(find.text('Dernière version reçue le 05/12 à 07:04.'), findsOneWidget);
      // L'accueil hors service complet garde son bouton.
      expect(button(fr.planningRefresh), findsOneWidget);
    });
  });

  group('« Ce n\'est pas moi »', () {
    testWidgets('demande confirmation, puis met fin à la session', (tester) async {
      final FakeSignOut signOut = FakeSignOut();
      await pumpService(
        tester,
        FakeShiftGateway(),
        planning: FakePlanningGateway(shifts: demoPlanning()),
        signOut: signOut,
      );

      expect(tester.getSize(button(fr.servicePlanningNotMe)).height, greaterThanOrEqualTo(64));
      await tester.tap(button(fr.servicePlanningNotMe));
      await tester.pumpAndSettle();
      expect(find.text(fr.servicePlanningNotMeTitle), findsOneWidget);
      expect(find.text(fr.servicePlanningNotMeText), findsOneWidget);
      expect(find.text(fr.serviceSignOutConfirmText), findsNothing);
      expect(fr.servicePlanningNotMeTitle, 'La session ouverte n’est pas la vôtre\u00a0?');
      expect(signOut.calls, 0);

      await tester.tap(inDialog(fr.serviceSignOutCancel));
      await tester.pumpAndSettle();
      expect(signOut.calls, 0);

      await tester.tap(button(fr.servicePlanningNotMe));
      await tester.pumpAndSettle();
      // La police de test, plus large qu'Outfit, rallonge les textes : la confirmation
      // défile alors, et le second bouton peut être sous le bas de l'écran.
      await tester.ensureVisible(inDialog(fr.serviceSignOut));
      await tester.pumpAndSettle();
      await tester.tap(inDialog(fr.serviceSignOut));
      await tester.pumpAndSettle();
      expect(signOut.calls, 1);
    });

    testWidgets('avec des actions pas encore envoyées, la confirmation annonce leur perte', (tester) async {
      await pumpService(
        tester,
        FakeShiftGateway(),
        extra: <Override>[pendingActionCountProvider.overrideWithValue(() async => 2)],
      );

      await tester.tap(button(fr.servicePlanningNotMe));
      await tester.pumpAndSettle();

      expect(find.text(fr.servicePlanningNotMeTitle), findsOneWidget);
      expect(find.text(fr.serviceSignOutPending(2)), findsOneWidget);
    });
  });

  group('formats', () {
    test('jour : aujourd\'hui, demain, puis jour de la semaine et date (jour de Dakar)', () {
      final DateTime now = DateTime.utc(2026, 12, 5, 23, 30);
      expect(planningDayOffset(DateTime.utc(2026, 12, 5, 0, 1), now), 0);
      expect(planningDayOffset(DateTime.utc(2026, 12, 6, 7), now), 1);
      expect(planningDayLabel(fr, DateTime.utc(2026, 12, 5, 7), now), fr.planningToday);
      expect(planningDayLabel(fr, DateTime.utc(2026, 12, 6, 7), now), fr.planningTomorrow);
      expect(planningDayLabel(fr, DateTime.utc(2026, 12, 8, 7), now), 'Mardi 8 décembre');
      expect(planningDayLabel(fr, DateTime.utc(2027, 1, 1, 7), now), 'Vendredi 1er janvier');
    });

    test('heures : HH:MM – HH:MM avec espaces insécables autour du tiret', () {
      final PlannedShift shift = demoPlannedShift(
        startsAt: DateTime.utc(2026, 12, 5, 7),
        endsAt: DateTime.utc(2026, 12, 5, 15, 30),
      );
      expect(planningHours(shift), '07:00\u00a0–\u00a015:30');
    });

    test('dernière version reçue : date JJ/MM et heure HH:MM de Dakar', () {
      expect(planningLastReceived(fr, DateTime.utc(2026, 10, 23, 6, 12)), 'Dernière version reçue le 23/10 à 06:12.');
    });
  });
}
