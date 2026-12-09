import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:chauffeur/features/service/service_screen.dart';
import 'package:chauffeur/features/service/service_state.dart';
import 'package:chauffeur/features/service/shift_gateway.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/offline_strip.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/features/service/widgets/tricycle_icon.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'service_fakes.dart';

void main() {
  setUpAll(DakarTime.ensureInitialized);

  final AppLocalizations fr = frTexts();

  /// Bouton `ServiceButton` portant ce libellé.
  Finder button(String label) => find.widgetWithText(ServiceButton, label);

  /// Le `TextButton` sous-jacent : `onPressed == null` veut dire inactif.
  TextButton textButton(WidgetTester tester, String label) =>
      tester.widget<TextButton>(find.descendant(of: button(label), matching: find.byType(TextButton)));

  Future<void> goToChecklist(WidgetTester tester) async {
    await tester.tap(button(fr.serviceStart));
    await tester.pumpAndSettle();
  }

  Future<void> goToOdometer(WidgetTester tester) async {
    await goToChecklist(tester);
    await tapAllChecklistPoints(tester, fr);
    await tester.tap(button(fr.serviceChecklistOk));
    await tester.pumpAndSettle();
  }

  group('accueil « Hors service »', () {
    testWidgets('annonce « Hors service », le rappel de position et l\'action d\'ouvrir', (tester) async {
      await pumpService(tester, FakeShiftGateway());

      expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
      expect(find.text(fr.serviceOffDutyPosition), findsOneWidget);
      expect(find.text('Tricycle 02'), findsOneWidget);
      expect(find.text('DEMO-ZG-02'), findsOneWidget);
      expect(textButton(tester, fr.serviceStart).onPressed, isNotNull);
      expect(find.byType(OfflineStrip), findsNothing);
    });

    testWidgets('le logo officiel est affiché avec son libellé', (tester) async {
      await pumpService(tester, FakeShiftGateway());

      expect(find.byType(FidjuLogo), findsOneWidget);
      expect(tester.widget<FidjuLogo>(find.byType(FidjuLogo)).semanticLabel, fr.logoLabel);
    });

    testWidgets('lecture en cours : message de chargement, pas d\'action', (tester) async {
      final Completer<void> release = Completer<void>();
      addTearDown(() => release.isCompleted ? null : release.complete());

      await pumpService(tester, _SlowGateway(release.future), settle: false);

      expect(find.text(fr.serviceLoading), findsOneWidget);
      expect(button(fr.serviceStart), findsNothing);
    });

    testWidgets('sans réseau : bandeau « Hors réseau », l\'ouverture reste possible', (tester) async {
      await pumpService(
        tester,
        FakeShiftGateway()..loadError = const NetworkUnavailable(NetworkFailure.unreachable),
      );

      expect(find.text(fr.serviceOfflineBanner), findsOneWidget);
      expect(fr.serviceOfflineBanner, 'Hors réseau');
      expect(find.textContaining('envoy'), findsNothing, reason: 'aucune phrase d\'envoi différé avant la demande');
      expect(find.text('Véhicule inconnu'), findsNothing);
      expect(find.text('Tricycle 02'), findsNothing, reason: 'côté droit de l\'en-tête vide, rien d\'inventé');
      expect(textButton(tester, fr.serviceStart).onPressed, isNotNull);
    });

    testWidgets('aucun véhicule associé : bouton inactif, raison écrite au-dessus', (tester) async {
      await pumpService(
        tester,
        FakeShiftGateway(context: const ServiceContext()),
      );

      expect(textButton(tester, fr.serviceStart).onPressed, isNull);
      final Finder reason = find.text(fr.serviceStartDisabledNoVehicle);
      expect(reason, findsOneWidget);
      expect(tester.getBottomLeft(reason).dy, lessThan(tester.getTopLeft(button(fr.serviceStart)).dy));
    });

    testWidgets('lecture refusée : message clair, bouton « Réessayer »', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..loadError = const ApiProblem(status: 403, code: 'TABLET_REVOKED', traceId: 'trace-42');
      await pumpService(tester, gateway);

      expect(find.text(fr.serviceLoadFailedTitle), findsOneWidget);
      expect(find.text(fr.serviceFailureTabletRefused), findsOneWidget);
      expect(find.text(fr.serviceTrace('trace-42')), findsOneWidget);

      gateway.loadError = null;
      await tester.tap(button(fr.serviceRefresh));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
    });

    testWidgets('échec de lecture générique : texte de lecture, jamais « refusé », « Actualiser » seul', (tester) async {
      await pumpService(tester, FakeShiftGateway()..loadError = StateError('illisible'));

      expect(find.text(fr.serviceLoadFailedText), findsOneWidget);
      expect(find.textContaining('refus'), findsNothing);
      expect(button(fr.serviceRefresh), findsOneWidget);
      expect(button(fr.serviceRetry), findsNothing);
    });

    testWidgets('service déjà ouvert : « Disponible » d\'emblée', (tester) async {
      await pumpService(
        tester,
        FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
      );

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.serviceAvailableSince('Tricycle 02', '07:04')), findsOneWidget);
    });

    testWidgets('« Course hélée » porte le pictogramme tricycle du prototype', (tester) async {
      await pumpService(
        tester,
        FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
      );

      final Finder hailed = find.widgetWithText(ServiceButton, fr.hailedButton);
      expect(hailed, findsOneWidget);
      final Finder picto = find.descendant(of: hailed, matching: find.byType(TricycleIcon));
      expect(picto, findsOneWidget);
      expect(tester.getSize(picto), const Size.square(36));
      expect(
        find.descendant(of: hailed, matching: find.byIcon(Icons.electric_rickshaw)),
        findsNothing,
      );
    });
  });

  group('contrôle avant service', () {
    testWidgets('aucun point coché, bouton inactif, raison écrite au-dessus du bouton', (tester) async {
      await pumpService(tester, FakeShiftGateway());
      await goToChecklist(tester);

      expect(find.text(fr.serviceChecklistTitle), findsOneWidget);
      for (final String label in <String>[
        fr.serviceCheckTiresAndBrakes,
        fr.serviceCheckLightsAndHorn,
        fr.serviceCheckCleanCabin,
        fr.serviceCheckPhoneMounted,
      ]) {
        expect(find.text(label), findsOneWidget);
      }
      expect(find.byIcon(Icons.check), findsNothing, reason: 'le téléphone ne coche rien');
      expect(textButton(tester, fr.serviceChecklistOk).onPressed, isNull);
      final Finder reason = find.text(fr.serviceChecklistReason(0));
      expect(reason, findsOneWidget);
      expect(
        tester.getBottomLeft(reason).dy,
        lessThanOrEqualTo(tester.getTopLeft(button(fr.serviceChecklistOk)).dy),
        reason: 'la raison est écrite au-dessus du bouton',
      );
    });

    testWidgets('le compte suit les points touchés ; le bouton reste inactif jusqu\'au quatrième', (tester) async {
      await pumpService(tester, FakeShiftGateway());
      await goToChecklist(tester);

      await tapPoint(tester, fr.serviceCheckTiresAndBrakes);
      expect(find.text(fr.serviceChecklistReason(1)), findsOneWidget);
      await tapPoint(tester, fr.serviceCheckLightsAndHorn);
      await tapPoint(tester, fr.serviceCheckCleanCabin);
      expect(find.text(fr.serviceChecklistReason(3)), findsOneWidget);
      expect(textButton(tester, fr.serviceChecklistOk).onPressed, isNull);

      await tapPoint(tester, fr.serviceCheckPhoneMounted);
      expect(find.text(fr.serviceChecklistComplete), findsOneWidget);
      expect(textButton(tester, fr.serviceChecklistOk).onPressed, isNotNull);
    });

    testWidgets('toucher un bouton inactif ne change rien', (tester) async {
      await pumpService(tester, FakeShiftGateway());
      await goToChecklist(tester);

      await tester.tap(button(fr.serviceChecklistOk), warnIfMissed: false);
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceChecklistTitle), findsOneWidget);
      expect(find.text(fr.serviceOdometerTitle), findsNothing);
    });

    testWidgets('« Signaler un problème » reste possible à tout moment et ne promet aucun envoi', (tester) async {
      await pumpService(tester, FakeShiftGateway());
      await goToChecklist(tester);

      expect(textButton(tester, fr.serviceReportProblem).onPressed, isNotNull);
      await tester.tap(button(fr.serviceReportProblem));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceReportUnavailableTitle), findsOneWidget);
      expect(find.text(fr.serviceReportUnavailableText), findsOneWidget);
      expect(fr.serviceReportUnavailableText, isNot(contains('sera signalé')));

      await tester.tap(button(fr.serviceClose));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceReportUnavailableTitle), findsNothing);
      expect(find.text(fr.serviceChecklistTitle), findsOneWidget);
    });

    testWidgets('la raison et les points sont lus par les lecteurs d\'écran', (tester) async {
      final SemanticsHandle handle = tester.ensureSemantics();
      await pumpService(tester, FakeShiftGateway());
      await goToChecklist(tester);

      expect(
        find.bySemanticsLabel(fr.serviceCheckLabelNotVerified(fr.serviceCheckCleanCabin)),
        findsOneWidget,
      );
      await tapPoint(tester, fr.serviceCheckCleanCabin);
      expect(
        find.bySemanticsLabel(fr.serviceCheckLabelVerified(fr.serviceCheckCleanCabin)),
        findsOneWidget,
      );
      handle.dispose();
    });
  });

  group('kilométrage et ouverture', () {
    testWidgets('parcours nominal : contrôle, relevé, envoi, puis « Disponible »', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      await pumpService(tester, gateway);
      await goToOdometer(tester);

      expect(find.text(fr.serviceOdometerTitle), findsOneWidget);
      expect(find.text(fr.serviceOdometerLast('12\u00a0480\u00a0km')), findsOneWidget);
      await typeKm(tester, '12486');
      expect(find.text('12\u00a0486'), findsOneWidget);

      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();

      expect(gateway.openedWith, <int>[12486]);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.serviceAvailableWaiting), findsOneWidget);
    });

    testWidgets('« Effacer » retire le dernier chiffre', (tester) async {
      await pumpService(tester, FakeShiftGateway());
      await goToOdometer(tester);

      await typeKm(tester, '124');
      await tester.tap(find.byKey(const ValueKey<String>('touche-effacer')));
      await tester.pump();

      expect(find.text('12'), findsOneWidget);
    });

    testWidgets('validation sans chiffre : message, rien n\'est envoyé', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      await pumpService(tester, gateway);
      await goToOdometer(tester);

      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceFailureOdometerMissing), findsOneWidget);
      expect(gateway.openedWith, isEmpty);
    });

    testWidgets('envoi en cours : l\'état est annoncé, pas de faux succès', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway()..gate = Completer<void>();
      await pumpService(tester, gateway);
      await goToOdometer(tester);
      await typeKm(tester, '12486');

      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pump();

      expect(find.text(fr.serviceSending), findsOneWidget);
      expect(find.text(fr.serviceAvailableTitle), findsNothing);

      gateway.gate!.complete();
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    });

    testWidgets('relevé inférieur au dernier : erreur du cœur sous le champ, relevé gardé', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..answer = ((int km) => const ShiftRefused(ServiceFailure.odometerInvalid));
      await pumpService(tester, gateway);
      await goToOdometer(tester);
      await typeKm(tester, '12400');

      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceFailureOdometerInvalid('12\u00a0480\u00a0km')), findsOneWidget);
      expect(find.text('12\u00a0400'), findsOneWidget);
      expect(find.text(fr.serviceAvailableTitle), findsNothing);
    });
  });

  group('avertissement de relevé élevé', () {
    Future<void> reachWarning(WidgetTester tester, FakeShiftGateway gateway) async {
      await pumpService(tester, gateway);
      await goToOdometer(tester);
      await typeKm(tester, '92480');
      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();
    }

    testWidgets('affiche dernier relevé, relevé saisi et écart, avec « Corriger » et « C\'est bien ça »', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      await reachWarning(tester, gateway);

      expect(find.text(fr.serviceWarningTitle), findsOneWidget);
      expect(find.text('12\u00a0480\u00a0km'), findsOneWidget);
      expect(find.text('92\u00a0480\u00a0km'), findsOneWidget);
      expect(find.text(fr.serviceWarningGapKm('80\u00a0000\u00a0km')), findsOneWidget);
      expect(find.text(fr.serviceWarningText), findsOneWidget);
      expect(textButton(tester, fr.serviceWarningFix).onPressed, isNotNull);
      expect(textButton(tester, fr.serviceWarningConfirm).onPressed, isNotNull);
      expect(gateway.openedWith, isEmpty);
    });

    testWidgets('« Corriger » rend la saisie, relevé conservé', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      await reachWarning(tester, gateway);

      await tester.tap(button(fr.serviceWarningFix));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceOdometerTitle), findsOneWidget);
      expect(find.text('92\u00a0480'), findsOneWidget);
      expect(gateway.openedWith, isEmpty);
    });

    testWidgets('« C\'est bien ça » envoie le relevé : il n\'est jamais refusé par le téléphone', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      await reachWarning(tester, gateway);

      await tester.tap(button(fr.serviceWarningConfirm));
      await tester.pumpAndSettle();

      expect(gateway.openedWith, <int>[92480]);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    });

    testWidgets('pas d\'avertissement à 300 km d\'écart exactement', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      await pumpService(tester, gateway);
      await goToOdometer(tester);
      await typeKm(tester, '12780');

      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceWarningTitle), findsNothing);
      expect(gateway.openedWith, <int>[12780]);
    });
  });

  group('sans réseau et erreurs du cœur', () {
    testWidgets('échec réseau : « enregistrée sur le téléphone », jamais « Disponible »', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('k1'));
      await pumpService(tester, gateway);
      await goToOdometer(tester);
      await typeKm(tester, '12486');

      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceQueuedTitle), findsOneWidget);
      expect(find.text(fr.serviceQueuedText), findsOneWidget);
      expect(find.text(fr.serviceQueuedKeepOn), findsOneWidget);
      expect(find.text(fr.serviceAvailableTitle), findsNothing);
      expect(fr.serviceQueuedText, contains('pas encore ouvert'));
    });

    testWidgets('ouverture en file puis acceptée : « Disponible » apparaît seulement alors', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('k1'));
      await pumpService(tester, gateway);
      await goToOdometer(tester);
      await typeKm(tester, '12486');
      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceAvailableTitle), findsNothing);

      gateway.emit('k1', ShiftOpened(demoShift()));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    });

    testWidgets('erreur du cœur (véhicule déjà en service) : message clair, référence, puis retour', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..answer = ((int km) => const ShiftRefused(ServiceFailure.vehicleInShift, traceId: 'trace-5'));
      await pumpService(tester, gateway);
      await goToOdometer(tester);
      await typeKm(tester, '12486');

      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceRefusedTitle), findsOneWidget);
      expect(find.text(fr.serviceFailureVehicleInShift), findsOneWidget);
      expect(find.text(fr.serviceTrace('trace-5')), findsOneWidget);
      expect(find.text(fr.serviceAvailableTitle), findsNothing);

      await tester.tap(button(fr.serviceRetry));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceOdometerTitle), findsOneWidget);
      expect(find.text('12\u00a0486'), findsOneWidget);
    });

    testWidgets('service déjà ouvert côté cœur : « Actualiser » le retrouve', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..answer = ((int km) => const ShiftRefused(ServiceFailure.shiftAlreadyOpen));
      await pumpService(tester, gateway);
      await goToOdometer(tester);
      await typeKm(tester, '12486');
      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceFailureShiftAlreadyOpen), findsOneWidget);

      gateway.context = ServiceContext(openShift: demoShift());
      await tester.tap(button(fr.serviceRefresh));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    });

    testWidgets('« Annuler » après un refus ramène à l\'accueil sans rien envoyer de plus', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..answer = ((int km) => const ShiftRefused(ServiceFailure.refused));
      await pumpService(tester, gateway);
      await goToOdometer(tester);
      await typeKm(tester, '12486');
      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();

      await tester.tap(button(fr.serviceBack));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
      expect(gateway.openedWith, hasLength(1));
    });

    testWidgets('erreur interne à l\'envoi : état incertain, « Actualiser » sans « Réessayer »', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway()..openError = StateError('panne');
      await pumpService(tester, gateway);
      await goToOdometer(tester);
      await typeKm(tester, '12486');

      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceUncertainTitle), findsOneWidget);
      expect(find.text(fr.serviceUncertainText), findsOneWidget);
      expect(find.text(fr.serviceAvailableTitle), findsNothing);
      expect(find.text(fr.serviceRefusedTitle), findsNothing);
      expect(button(fr.serviceRetry), findsNothing);

      gateway.openError = null;
      gateway.context = ServiceContext(openShift: demoShift());
      await tester.tap(button(fr.serviceRefresh));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(gateway.openedWith, hasLength(1));
    });

    testWidgets('ouverture en file : bandeau « Hors réseau » et phrase d\'envoi différé dans le corps', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('k1'));
      await pumpService(tester, gateway);
      await goToOdometer(tester);
      await typeKm(tester, '12486');
      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();

      expect(find.byType(OfflineStrip), findsOneWidget);
      expect(find.text(fr.serviceQueuedText), findsOneWidget);
    });

    testWidgets('ouverture purgée de la file : « Actualiser » mène à un état honnête, puis « Prendre mon service »', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway()..answer = ((int km) => const ShiftQueued('k1'));
      await pumpService(tester, gateway);
      await goToOdometer(tester);
      await typeKm(tester, '12486');
      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceQueuedTitle), findsOneWidget);

      gateway.pendingKey = null;
      await tester.tap(button(fr.serviceRefresh));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceExpiredTitle), findsOneWidget);
      expect(find.text(fr.serviceExpiredText), findsOneWidget);
      expect(find.text(fr.serviceQueuedTitle), findsNothing);
      expect(find.text(fr.serviceAvailableTitle), findsNothing);
      expect(fr.serviceExpiredText, contains('téléphone'));
      expect(fr.serviceExpiredText, isNot(contains('renvoy')));
      expect(button(fr.serviceRefresh), findsNothing);

      await tester.tap(button(fr.serviceStart));
      await tester.pumpAndSettle();
      expect(find.text(fr.serviceChecklistOk), findsOneWidget);
    });

    testWidgets('refus définitif : « Retour » principal au-dessus de « Réessayer » en contour de 64 dp', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway()
        ..answer = ((int km) => const ShiftRefused(ServiceFailure.vehicleInShift));
      await pumpService(tester, gateway);
      await goToOdometer(tester);
      await typeKm(tester, '12486');
      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pumpAndSettle();

      expect(tester.getSize(button(fr.serviceBack)).height, greaterThanOrEqualTo(72));
      expect(tester.getSize(button(fr.serviceRetry)).height, inInclusiveRange(64, 71));
      expect(tester.getTopLeft(button(fr.serviceBack)).dy, lessThan(tester.getTopLeft(button(fr.serviceRetry)).dy));
    });

    testWidgets('lecture impossible : titre « Lecture impossible », en-tête sans « Véhicule inconnu »', (tester) async {
      await pumpService(tester, FakeShiftGateway()..loadError = StateError('illisible'));

      expect(find.text('Lecture impossible'), findsOneWidget);
      expect(find.text(fr.serviceLoadFailedText), findsOneWidget);
      expect(find.text('Véhicule inconnu'), findsNothing);
    });

    testWidgets('envoi en cours : arc noir sur anneau gris clair de 48 dp au moins', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway()..gate = Completer<void>();
      await pumpService(tester, gateway);
      await goToOdometer(tester);
      await typeKm(tester, '12486');
      await tester.tap(button(fr.serviceOdometerValidate));
      await tester.pump();

      final Finder spinner = find.byType(CircularProgressIndicator);
      expect(spinner, findsOneWidget);
      final CircularProgressIndicator indicator = tester.widget(spinner);
      expect(indicator.color, FidjuColors.black);
      expect(indicator.backgroundColor, FidjuColors.gray200);
      expect(indicator.value, isNull, reason: 'animé');
      expect(tester.getSize(spinner).width, greaterThanOrEqualTo(48));
      gateway.gate!.complete();
      await tester.pumpAndSettle();
    });

    testWidgets('à 130 % : défiler et toucher les quatre points rend « Tout est en ordre » actif, à 72 dp', (tester) async {
      await pumpService(tester, FakeShiftGateway(), textScale: 1.3);
      await goToChecklist(tester);

      await tapAllChecklistPoints(tester, fr);

      expect(find.text(fr.serviceChecklistComplete), findsOneWidget);
      expect(textButton(tester, fr.serviceChecklistOk).onPressed, isNotNull);
      expect(tester.getSize(button(fr.serviceChecklistOk)).height, greaterThanOrEqualTo(72));
      expect(tester.takeException(), isNull);
    });

    testWidgets('l\'icône de « Signaler un problème » reste groupée avec son libellé sur deux lignes', (tester) async {
      await pumpService(tester, FakeShiftGateway(), textScale: 2.0);
      await goToChecklist(tester);

      final Finder icon = find.descendant(of: button(fr.serviceReportProblem), matching: find.byIcon(Icons.report_problem_outlined));
      final Finder label = find.descendant(of: button(fr.serviceReportProblem), matching: find.text(fr.serviceReportProblem));
      expect(tester.getTopRight(icon).dx, lessThan(tester.getTopLeft(label).dx + 12));
      expect(tester.getTopLeft(icon).dx, greaterThan(tester.getTopLeft(button(fr.serviceReportProblem)).dx + 8));
    });

    testWidgets('chaque raison de refus a son texte français', (tester) async {
      for (final ServiceFailure failure in ServiceFailure.values) {
        final String text = _failureText(fr, failure);
        expect(text, isNotEmpty, reason: failure.name);
        expect(text.toLowerCase(), isNot(contains('tablette')), reason: failure.name);
      }
    });
  });

  group('accessibilité et textes', () {
    testWidgets('zones tactiles : boutons d\'action de 72 dp et 64 dp, cases et touches de 64 dp au moins', (tester) async {
      await pumpService(tester, FakeShiftGateway());
      expect(tester.getSize(button(fr.serviceStart)).height, greaterThanOrEqualTo(72));

      await goToChecklist(tester);
      for (final String label in <String>[
        fr.serviceCheckTiresAndBrakes,
        fr.serviceCheckLightsAndHorn,
        fr.serviceCheckCleanCabin,
        fr.serviceCheckPhoneMounted,
      ]) {
        final Finder tile = find.ancestor(of: find.text(label), matching: find.byType(InkWell)).first;
        expect(tester.getSize(tile).height, greaterThanOrEqualTo(64), reason: label);
      }
      expect(tester.getSize(button(fr.serviceChecklistOk)).height, greaterThanOrEqualTo(72));
      expect(tester.getSize(button(fr.serviceReportProblem)).height, greaterThanOrEqualTo(64));

      await tapAllChecklistPoints(tester, fr);
      await tester.tap(button(fr.serviceChecklistOk));
      await tester.pumpAndSettle();
      for (final String key in <String>['1', '5', '9', '0', 'effacer']) {
        final Size size = tester.getSize(find.byKey(ValueKey<String>('touche-$key')));
        expect(size.height, greaterThanOrEqualTo(64), reason: key);
        expect(size.width, greaterThanOrEqualTo(64), reason: key);
      }
      expect(tester.getSize(button(fr.serviceOdometerValidate)).height, greaterThanOrEqualTo(72));
    });

    for (final double scale in <double>[1.3, 2.0]) {
      testWidgets('aucun débordement à ${(scale * 100).round()} % de taille de texte', (tester) async {
        await pumpService(tester, FakeShiftGateway(), textScale: scale);
        expect(tester.takeException(), isNull);
        await goToChecklist(tester);
        expect(tester.takeException(), isNull);
        await tapAllChecklistPoints(tester, fr);
        await tester.tap(button(fr.serviceChecklistOk), warnIfMissed: false);
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
      });
    }

    testWidgets('le geste « retour » recule d\'une étape et n\'envoie rien', (tester) async {
      final FakeShiftGateway gateway = FakeShiftGateway();
      await pumpService(tester, gateway);
      await goToOdometer(tester);

      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceOffDutyTitle), findsOneWidget);
      expect(gateway.openedWith, isEmpty);
    });

    test('les textes du service disent « téléphone », jamais « tablette » (ADR 0058)', () {
      final Map<String, Object?> arb =
          jsonDecode(File('lib/l10n/app_fr.arb').readAsStringSync()) as Map<String, Object?>;
      final Iterable<MapEntry<String, Object?>> service = arb.entries.where(
        (MapEntry<String, Object?> e) => e.key.startsWith('service') && e.value is String,
      );
      expect(service, isNotEmpty);
      for (final MapEntry<String, Object?> entry in service) {
        expect((entry.value! as String).toLowerCase(), isNot(contains('tablette')), reason: entry.key);
      }
      expect(fr.serviceCheckPhoneMounted.toLowerCase(), contains('téléphone'));
    });

    test('français seul : le fichier de traduction du service n\'a pas d\'autre langue (ADR 0057)', () {
      expect(AppLocalizations.supportedLocales, const <Locale>[Locale('fr')]);
    });
  });
}

/// Passerelle dont la lecture attend un signal : l'écran de chargement reste affiché.
class _SlowGateway extends FakeShiftGateway {
  _SlowGateway(this._release);

  final Future<void> _release;

  @override
  Future<ServiceContext> loadContext() async {
    await _release;
    return super.loadContext();
  }
}

String _failureText(AppLocalizations fr, ServiceFailure failure) =>
    failureText(fr, const ServiceState().copyWith(failure: failure));
