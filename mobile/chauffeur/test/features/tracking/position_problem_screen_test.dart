import 'dart:async';

import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/features/service/widgets/service_scaffold.dart';
import 'package:chauffeur/features/tracking/tracking_providers.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../service/service_fakes.dart';
import 'tracking_fakes.dart' show FakeLocationReader;

/// Lecteur de position qui note les ouvertures de réglages.
class RecordingReader extends FakeLocationReader {
  int locationSettingsOpened = 0;
  int appSettingsOpened = 0;

  @override
  Future<bool> openLocationSettings() async {
    locationSettingsOpened++;
    return true;
  }

  @override
  Future<bool> openAppSettings() async {
    appSettingsOpened++;
    return true;
  }
}

void main() {
  setUpAll(DakarTime.ensureInitialized);

  final AppLocalizations fr = frTexts();

  Finder button(String label) => find.widgetWithText(ServiceButton, label);

  ServiceContext openContext() => ServiceContext(openShift: demoShift());

  late StreamController<PositionProblem?> problems;

  setUp(() => problems = StreamController<PositionProblem?>.broadcast());
  tearDown(() => problems.close());

  /// « Disponible » affiché, puis le problème de position annoncé par le suivi.
  Future<void> pumpWith(
    WidgetTester tester, {
    PositionProblem? problem,
    RecordingReader? reader,
    Future<void> Function()? retry,
    double textScale = 1.0,
  }) async {
    await pumpService(
      tester,
      FakeShiftGateway(context: openContext()),
      positionProblems: problems.stream,
      positionRetry: retry,
      locationReader: reader,
      textScale: textScale,
    );
    if (problem != null) {
      problems.add(problem);
      await tester.pumpAndSettle();
    }
  }

  void expectNoDisponibleActions() {
    expect(find.text(fr.serviceAvailableTitle), findsNothing);
    expect(find.text(fr.hailedButton), findsNothing);
    expect(find.text(fr.serviceCloseShift), findsNothing);
  }

  group('position introuvable', () {
    testWidgets('titre, texte et consigne de la maquette ; « Réessayer la position » seul bouton', (tester) async {
      await pumpWith(tester, problem: PositionProblem.notFound);

      expect(find.text('Position introuvable'), findsOneWidget);
      expect(
        find.text('Le téléphone ne trouve pas sa position. FIDJU ne voit plus votre tricycle sur la carte.'),
        findsOneWidget,
      );
      expect(
        find.text('Placez le téléphone à découvert, puis touchez « Réessayer la position ».'),
        findsOneWidget,
      );
      expect(button('Réessayer la position'), findsOneWidget);
      expect(button(fr.positionOpenSettings), findsNothing);
      expect(button(fr.positionOpenAppSettings), findsNothing);
      expectNoDisponibleActions();
    });

    testWidgets('« Réessayer la position » est le bouton principal (jaune, 72 dp au moins)', (tester) async {
      await pumpWith(tester, problem: PositionProblem.notFound);

      expect(tester.widget<ServiceButton>(button(fr.positionRetry)).kind, ServiceButtonKind.primary);
      expect(tester.getSize(button(fr.positionRetry)).height, greaterThanOrEqualTo(72));
    });

    testWidgets('« Réessayer » relance une lecture ; l\'écran revient à « Disponible » quand la position est retrouvée', (tester) async {
      int retries = 0;
      await pumpWith(
        tester,
        problem: PositionProblem.notFound,
        retry: () async {
          retries++;
          problems.add(null);
        },
      );

      await tester.tap(button(fr.positionRetry));
      await tester.pumpAndSettle();

      expect(retries, 1);
      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(find.text(fr.positionNotFoundTitle), findsNothing);
    });

    testWidgets('« Réessayer » sans position retrouvée : l\'écran reste, le bouton redevient actif', (tester) async {
      final Completer<void> reading = Completer<void>();
      await pumpWith(tester, problem: PositionProblem.notFound, retry: () => reading.future);

      await tester.tap(button(fr.positionRetry));
      await tester.pump();
      expect(
        tester.widget<TextButton>(find.descendant(of: button(fr.positionRetry), matching: find.byType(TextButton))).onPressed,
        isNull,
        reason: 'lecture en cours : pas de double lecture',
      );

      reading.complete();
      await tester.pumpAndSettle();

      expect(find.text(fr.positionNotFoundTitle), findsOneWidget);
      expect(
        tester.widget<TextButton>(find.descendant(of: button(fr.positionRetry), matching: find.byType(TextButton))).onPressed,
        isNotNull,
      );
    });

    testWidgets('un retour de la position sans toucher à rien : « Disponible » revient seul', (tester) async {
      await pumpWith(tester, problem: PositionProblem.notFound);

      problems.add(null);
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
      expect(button(fr.hailedButton), findsOneWidget);
    });
  });

  group('localisation coupée', () {
    testWidgets('titre et texte de la maquette ; réglages en principal, « Réessayer » en secondaire', (tester) async {
      await pumpWith(tester, problem: PositionProblem.serviceDisabled);

      expect(find.text('Localisation coupée'), findsOneWidget);
      expect(
        find.text('La localisation du téléphone est désactivée. FIDJU ne voit plus votre tricycle sur la carte.'),
        findsOneWidget,
      );
      expect(find.textContaining('Placez le téléphone'), findsNothing, reason: 'pas de consigne sur cette variante');
      expect(tester.widget<ServiceButton>(button('Ouvrir les réglages de position')).kind, ServiceButtonKind.primary);
      expect(tester.widget<ServiceButton>(button('Réessayer la position')).kind, ServiceButtonKind.secondary);
      expect(
        tester.getTopLeft(button(fr.positionOpenSettings)).dy,
        lessThan(tester.getTopLeft(button(fr.positionRetry)).dy),
      );
      expectNoDisponibleActions();
    });

    testWidgets('« Ouvrir les réglages de position » ouvre l\'écran système de localisation', (tester) async {
      final RecordingReader reader = RecordingReader();
      await pumpWith(tester, problem: PositionProblem.serviceDisabled, reader: reader);

      await tester.tap(button(fr.positionOpenSettings));
      await tester.pumpAndSettle();

      expect(reader.locationSettingsOpened, 1);
      expect(reader.appSettingsOpened, 0);
      expect(find.text(fr.positionOffTitle), findsOneWidget);
    });

    testWidgets('« Réessayer » : retour à « Disponible » quand la position est retrouvée', (tester) async {
      await pumpWith(
        tester,
        problem: PositionProblem.serviceDisabled,
        retry: () async => problems.add(null),
      );

      await tester.tap(button(fr.positionRetry));
      await tester.pumpAndSettle();

      expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    });
  });

  group('autorisation refusée (choix ouvert)', () {
    testWidgets('même gabarit que « Localisation coupée », texte existant du refus', (tester) async {
      await pumpWith(tester, problem: PositionProblem.denied);

      expect(find.text('Localisation non autorisée'), findsOneWidget);
      expect(find.text(fr.hailedPositionDenied), findsOneWidget);
      expect(fr.positionDeniedText, fr.hailedPositionDenied);
      expect(tester.widget<ServiceButton>(button(fr.positionOpenAppSettings)).kind, ServiceButtonKind.primary);
      expect(tester.widget<ServiceButton>(button(fr.positionRetry)).kind, ServiceButtonKind.secondary);
      expectNoDisponibleActions();
    });

    testWidgets('le bouton principal ouvre les réglages de l\'app', (tester) async {
      final RecordingReader reader = RecordingReader();
      await pumpWith(tester, problem: PositionProblem.denied, reader: reader);

      await tester.tap(button(fr.positionOpenAppSettings));
      await tester.pumpAndSettle();

      expect(reader.appSettingsOpened, 1);
      expect(reader.locationSettingsOpened, 0);
    });
  });

  group('tenue et accessibilité', () {
    for (final PositionProblem problem in PositionProblem.values) {
      testWidgets('${problem.name} : sans défilement à 360 × 800 dp, boutons d\'au moins 64 dp', (tester) async {
        await pumpWith(tester, problem: problem);

        final ScrollableState body = tester.state<ScrollableState>(find.byType(Scrollable).first);
        expect(body.position.maxScrollExtent, 0, reason: 'le contenu tient sans défiler');
        for (final Element element in find.byType(ServiceButton).evaluate()) {
          expect(tester.getSize(find.byWidget(element.widget)).height, greaterThanOrEqualTo(64));
        }
        expect(tester.takeException(), isNull);
      });

      testWidgets('${problem.name} : texte à 200 % sans erreur de mise en page', (tester) async {
        await pumpWith(tester, problem: problem, textScale: 2.0);

        expect(tester.takeException(), isNull);
        expect(button(fr.positionRetry), findsOneWidget);
      });
    }

    for (final PositionProblem problem in PositionProblem.values) {
      testWidgets('${problem.name} : aucun indice de défilement à texte normal', (tester) async {
        await pumpWith(tester, problem: problem);

        expect(find.byKey(const ValueKey<String>('scroll-hint')), findsNothing, reason: 'tout tient');
      });

      testWidgets('${problem.name} : indice de défilement à 200 %, retiré en bas de la zone', (tester) async {
        const Key hint = ValueKey<String>('scroll-hint');

        await pumpWith(tester, problem: problem, textScale: 2.0);
        final ScrollableState body = tester.state<ScrollableState>(
          find.descendant(of: find.byType(ServiceScaffold), matching: find.byType(Scrollable)).first,
        );
        expect(body.position.maxScrollExtent, greaterThan(0), reason: 'le corps déborde à 200 %');
        expect(find.byKey(hint), findsOneWidget);

        body.position.jumpTo(body.position.maxScrollExtent);
        await tester.pump();
        await tester.pump();

        expect(find.byKey(hint), findsNothing, reason: 'en bas de la zone, l\'indice disparaît');
        expect(button(fr.positionRetry), findsOneWidget);
        expect(tester.takeException(), isNull);
      });
    }
  });
}
