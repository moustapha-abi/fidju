import 'package:chauffeur/features/payment/cash_gateway.dart' show CashDone, CashQueued;
import 'package:chauffeur/features/payment/wave_qr_gateway.dart' show WaveQrQueued;
import 'package:chauffeur/features/payment/wave_qr_screen.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/service_format.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/day_counters_view.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart';
import '../payment/wave_qr_fakes.dart';
import 'day_counters_fakes.dart';
import 'service_fakes.dart';

/// Compteurs du jour sur « Disponible » et sur « Course payée » (L1-DRV-01, L1-PAY-01).
void main() {
  setUpAll(DakarTime.ensureInitialized);

  final AppLocalizations fr = frTexts();

  Finder button(String label) => find.widgetWithText(ServiceButton, label);
  Finder rides = find.byKey(const ValueKey<String>('compteur-courses'));
  Finder cash = find.byKey(const ValueKey<String>('compteur-especes'));

  Future<FakeCloseGateway> pumpAvailable(
    WidgetTester tester, {
    FakeCloseGateway? close,
    double textScale = 1.0,
  }) async {
    final FakeCloseGateway gateway = close ?? (FakeCloseGateway()..summary = countersSummary());
    await pumpService(
      tester,
      FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
      close: gateway,
      textScale: textScale,
    );
    return gateway;
  }

  group('« Disponible »', () {
    testWidgets('montre les deux compteurs lus au cœur, en FCFA avec espace insécable', (tester) async {
      final FakeCloseGateway close = await pumpAvailable(tester);

      expect(find.descendant(of: rides, matching: find.text(fr.countersRides)), findsOneWidget);
      expect(find.descendant(of: rides, matching: find.text('5')), findsOneWidget);
      expect(find.descendant(of: cash, matching: find.text(fr.countersCash)), findsOneWidget);
      expect(find.descendant(of: cash, matching: find.text(formatFcfa(3500))), findsOneWidget);
      expect(formatFcfa(3500), contains('\u00a0FCFA'));
      // Au moins une lecture des compteurs (le parcours de fermeture relit aussi le service à l'arrivée).
      expect(close.summaryReads, greaterThanOrEqualTo(1));
      expect(fr.countersRides, 'Courses du jour');
      expect(fr.countersCash, 'Espèces à remettre');
    });

    testWidgets('placés entre le bloc d’état et « Course hélée »', (tester) async {
      await pumpAvailable(tester);

      final double state = tester.getRect(find.text(fr.serviceAvailableTitle)).bottom;
      final double counters = tester.getRect(rides).top;
      final double hailed = tester.getRect(button(fr.hailedButton)).top;
      // Ordre logique : état, compteurs, puis « Course hélée » (épinglée sous le corps défilant).
      expect(counters, greaterThan(state));
      expect(counters, lessThan(hailed));
      // Atteignables : le corps défile au-dessus des actions, sans les recouvrir.
      await tester.ensureVisible(rides);
      await tester.pump();
      expect(tester.getRect(rides).bottom, lessThanOrEqualTo(tester.getRect(button(fr.hailedButton)).top));
      expect(tester.getRect(cash).bottom, lessThanOrEqualTo(tester.getRect(button(fr.hailedButton)).top));
      // Côte à côte, même hauteur de ligne.
      expect(tester.getRect(rides).top, tester.getRect(cash).top);
      expect(tester.getRect(rides).right, lessThan(tester.getRect(cash).left));
    });

    testWidgets('libellé en #B9BCB3 sur la carte #262626 (charte)', (tester) async {
      await pumpAvailable(tester);

      final Text label = tester.widget<Text>(find.text(fr.countersRides));
      expect(label.style?.color, const Color(0xFFB9BCB3));
      final DecoratedBox card = tester.widget<DecoratedBox>(
        find.descendant(of: rides, matching: find.byType(DecoratedBox)).first,
      );
      expect((card.decoration as BoxDecoration).color, const Color(0xFF262626));
    });

    testWidgets('lecture sans réponse exploitable : un tiret, jamais un chiffre inventé', (tester) async {
      await pumpAvailable(tester, close: FakeCloseGateway());

      expect(find.descendant(of: rides, matching: find.text(fr.countersUnknown)), findsOneWidget);
      expect(find.descendant(of: cash, matching: find.text(fr.countersUnknown)), findsOneWidget);
      expect(find.text('0'), findsNothing);
      // « Course hélée » et « Fermer mon service » restent utilisables.
      expect(tester.widget<TextButton>(find.descendant(of: button(fr.hailedButton), matching: find.byType(TextButton))).onPressed, isNotNull);
      expect(tester.widget<TextButton>(find.descendant(of: button(fr.serviceCloseShift), matching: find.byType(TextButton))).onPressed, isNotNull);
    });

    for (final (String name, Object error) in <(String, Object)>[
      ('sans réseau', const NetworkUnavailable(NetworkFailure.unreachable)),
      ('401', const ApiProblem(status: 401)),
      ('403', const ApiProblem(status: 403, code: 'TABLET_REVOKED')),
    ]) {
      testWidgets('échec de lecture ($name) : tiret, gestes intacts, aucune exception', (tester) async {
        await pumpAvailable(tester, close: FakeCloseGateway()..summaryError = error);

        expect(find.text(fr.countersUnknown), findsNWidgets(2));
        expect(tester.takeException(), isNull);
        expect(button(fr.hailedButton), findsOneWidget);
        expect(button(fr.serviceCloseShift), findsOneWidget);
      });
    }

    testWidgets('lecture explicite du tiret pour la lecture vocale', (tester) async {
      await pumpAvailable(tester, close: FakeCloseGateway());

      final SemanticsHandle handle = tester.ensureSemantics();
      expect(
        find.bySemanticsLabel('${fr.countersRides} : ${fr.countersUnknownSemantics}'),
        findsOneWidget,
      );
      handle.dispose();
    });

    testWidgets('retour sur « Disponible » : les compteurs sont relus', (tester) async {
      final FakeCloseGateway close = await pumpAvailable(tester);
      final int before = close.summaryReads;
      expect(before, greaterThanOrEqualTo(1));

      // Course terminée et encaissée entre-temps : le cœur rend d'autres valeurs.
      close.summary = countersSummary(rides: 6, cash: 4000);
      await tester.tap(button(fr.serviceCloseShift));
      await tester.pumpAndSettle();
      await tester.tap(button(fr.serviceCloseBackToService));
      await tester.pumpAndSettle();

      expect(close.summaryReads, greaterThan(before));
      expect(find.descendant(of: rides, matching: find.text('6')), findsOneWidget);
      expect(find.descendant(of: cash, matching: find.text(formatFcfa(4000))), findsOneWidget);
    });

    testWidgets('relecture en échec : la dernière valeur lue reste affichée', (tester) async {
      final FakeCloseGateway close = await pumpAvailable(tester);

      close.summaryError = const NetworkUnavailable(NetworkFailure.unreachable);
      await tester.tap(button(fr.serviceCloseShift));
      await tester.pumpAndSettle();
      await tester.tap(button(fr.serviceCloseBackToService));
      await tester.pumpAndSettle();

      expect(find.descendant(of: rides, matching: find.text('5')), findsOneWidget);
      expect(find.descendant(of: cash, matching: find.text(formatFcfa(3500))), findsOneWidget);
    });

    testWidgets('texte agrandi : pas de débordement, « Course hélée » reste visible', (tester) async {
      await pumpAvailable(tester, textScale: 2.0);

      expect(tester.takeException(), isNull);
      expect(button(fr.hailedButton), findsOneWidget);
      expect(tester.getRect(button(fr.hailedButton)).bottom, lessThanOrEqualTo(800));
    });
  });

  group('« Course payée »', () {
    testWidgets('espèces : les deux compteurs précèdent « Je suis disponible »', (tester) async {
      final FakeCloseGateway close = FakeCloseGateway()..summary = countersSummary(rides: 6, cash: 4000);
      await pumpCash(tester, FakeCashGateway(), extra: seededCounters(close));
      await tester.tap(find.widgetWithText(RideButton, fr.cashConfirm(fr.offerAmountValue('500'))));
      await tester.pumpAndSettle();

      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(close.summaryReads, 1);
      expect(find.descendant(of: rides, matching: find.text('6')), findsOneWidget);
      expect(find.descendant(of: cash, matching: find.text(formatFcfa(4000))), findsOneWidget);
      final double available = tester.getRect(find.widgetWithText(RideButton, fr.cashAvailable)).top;
      expect(tester.getRect(rides).bottom, lessThan(available));
      expect(tester.getRect(cash).bottom, lessThan(available));
      expect(tester.getRect(find.text(fr.cashPaidTitle)).bottom, lessThan(tester.getRect(rides).top));
    });

    testWidgets('espèces : lecture en échec, tiret et « Je suis disponible » utilisable', (tester) async {
      final FakeCloseGateway close = FakeCloseGateway()..summaryError = const ApiProblem(status: 401);
      await pumpCash(tester, FakeCashGateway(), extra: seededCounters(close));
      await tester.tap(find.widgetWithText(RideButton, fr.cashConfirm(fr.offerAmountValue('500'))));
      await tester.pumpAndSettle();

      expect(find.text(fr.countersUnknown), findsNWidgets(2));
      expect(find.widgetWithText(RideButton, fr.cashAvailable), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('Wave QR : les deux compteurs précèdent « Je suis disponible »', (tester) async {
      final FakeCloseGateway close = FakeCloseGateway()..summary = countersSummary(rides: 6, cash: 4000);
      await pumpWaveQr(tester, FakeWaveQrGateway(), extra: seededCounters(close));
      await tester.tap(find.widgetWithText(RideButton, fr.waveQrDeclare));
      await tester.pumpAndSettle();

      expect(find.byType(WaveQrScreen), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(close.summaryReads, 1);
      expect(find.descendant(of: rides, matching: find.text('6')), findsOneWidget);
      expect(find.descendant(of: cash, matching: find.text(formatFcfa(4000))), findsOneWidget);
      final double available = tester.getRect(find.widgetWithText(RideButton, fr.cashAvailable)).top;
      expect(tester.getRect(rides).bottom, lessThan(available));
    });

    testWidgets('Wave QR : lecture en échec, tiret', (tester) async {
      final FakeCloseGateway close = FakeCloseGateway()
        ..summaryError = const NetworkUnavailable(NetworkFailure.unreachable);
      await pumpWaveQr(tester, FakeWaveQrGateway(), extra: seededCounters(close));
      await tester.tap(find.widgetWithText(RideButton, fr.waveQrDeclare));
      await tester.pumpAndSettle();

      expect(find.text(fr.countersUnknown), findsNWidgets(2));
      expect(tester.takeException(), isNull);
    });

    testWidgets('« Payée · en file » : les compteurs ne changent pas (charte), avant « Je suis disponible »', (tester) async {
      final FakeCloseGateway close = FakeCloseGateway()..summary = countersSummary(rides: 6, cash: 4000);
      await pumpCash(
        tester,
        FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1'),
        network: FakeNetworkStatus()..online = false,
        extra: seededCounters(close),
      );
      await tester.tap(find.widgetWithText(RideButton, fr.cashConfirm(fr.offerAmountValue('500'))));
      await tester.pumpAndSettle();

      expect(find.text(fr.waveQrQueuedPill), findsOneWidget);
      expect(find.text(fr.cashPaidTitle), findsNothing, reason: 'jamais « Course payée » tant que rien n’est reçu');
      // Valeurs du cœur, sans l'encaissement en file.
      expect(find.descendant(of: rides, matching: find.text('6')), findsOneWidget);
      expect(find.descendant(of: cash, matching: find.text(formatFcfa(4000))), findsOneWidget);
      // Sous la carte verte, atteignables par défilement au-dessus de « Je suis disponible ».
      expect(tester.getRect(rides).top, greaterThan(tester.getRect(find.text(fr.cashQueuedTitle)).bottom));
      await tester.ensureVisible(rides);
      await tester.pump();
      expect(
        tester.getRect(rides).bottom,
        lessThanOrEqualTo(tester.getRect(find.widgetWithText(RideButton, fr.cashAvailable)).top),
      );
    });

    testWidgets('« Payée · en file » puis encaissement reçu : compteurs relus sur « Course payée »', (tester) async {
      final FakeCloseGateway close = FakeCloseGateway()..summary = countersSummary(rides: 6, cash: 4000);
      final FakeCashGateway gateway = FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1');
      await pumpCash(tester, gateway, network: FakeNetworkStatus()..online = false, extra: seededCounters(close));
      await tester.tap(find.widgetWithText(RideButton, fr.cashConfirm(fr.offerAmountValue('500'))));
      await tester.pumpAndSettle();
      expect(find.text(fr.cashQueuedTitle), findsOneWidget);
      final int before = close.summaryReads;

      // Le cœur reçoit l'encaissement : la vue est recréée et relit le récapitulatif.
      close.summary = countersSummary(rides: 7, cash: 4500);
      gateway.emit('k1', CashDone(demoPayment()));
      await tester.pumpAndSettle();

      expect(find.text(fr.cashPaidTitle), findsOneWidget);
      expect(close.summaryReads, greaterThan(before));
      expect(find.descendant(of: rides, matching: find.text('7')), findsOneWidget);
      expect(find.descendant(of: cash, matching: find.text(formatFcfa(4500))), findsOneWidget);
    });

    testWidgets('Wave QR « Payée · en file » : compteurs présents', (tester) async {
      final FakeCloseGateway close = FakeCloseGateway()..summary = countersSummary();
      await pumpWaveQr(
        tester,
        FakeWaveQrGateway()..answer = (String _, int _) => const WaveQrQueued('k1'),
        network: FakeNetworkStatus()..online = false,
        extra: seededCounters(close),
      );
      await tester.tap(find.widgetWithText(RideButton, fr.waveQrDeclare));
      await tester.pumpAndSettle();

      expect(find.text(fr.waveQrQueuedPill), findsOneWidget);
      expect(find.byType(DayCountersView), findsOneWidget);
    });
  });
}
