import 'package:chauffeur/features/hailed/hailed_controller.dart';
import 'package:chauffeur/features/hailed/hailed_screen.dart';
import 'package:chauffeur/features/service/shift_models.dart';
import 'package:chauffeur/features/service/widgets/day_counters_view.dart';
import 'package:chauffeur/features/service/widgets/offline_strip.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../hailed/hailed_fakes.dart' show FakeHailedGateway, FakeLocationReader;
import '../payment/cash_fakes.dart' show FakeNetworkStatus;
import '../report/lost_report_harness.dart';
import '../ride/ride_captures_test.dart' show loadFonts;
import 'day_counters_fakes.dart';
import 'service_fakes.dart';

/// « Disponible » sans réseau (charte, gabarit « course ») : bloc gris, conséquence
/// écrite, bandeau « Hors réseau ».
void main() {
  setUpAll(DakarTime.ensureInitialized);
  // Vraies polices : la police de test, plus large qu'Outfit, fausserait la mise en page.
  setUpAll(loadFonts);

  final AppLocalizations fr = frTexts();
  const Color gray = Color(0xFF3A3A3A);

  Color blockColor(WidgetTester tester) {
    final Container block = tester.widget<Container>(
      find.ancestor(of: find.text(fr.serviceAvailableTitle), matching: find.byType(Container)).first,
    );
    return (block.decoration! as BoxDecoration).color!;
  }

  Future<void> pumpAvailable(
    WidgetTester tester,
    FakeNetworkStatus network, {
    double textScale = 1.0,
    FakeHailedGateway? hailed,
  }) => pumpService(
    tester,
    FakeShiftGateway(context: ServiceContext(openShift: demoShift())),
    close: FakeCloseGateway()..summary = countersSummary(rides: 6, cash: 4000),
    network: network,
    textScale: textScale,
    extra: <Override>[
      if (hailed != null) ...<Override>[
        hailedGatewayProvider.overrideWithValue(hailed),
        hailedLocationReaderProvider.overrideWithValue(FakeLocationReader()),
        hailedClockProvider.overrideWithValue(() => demoNow),
      ],
    ],
  );

  Future<void> signal(WidgetTester tester, FakeNetworkStatus network, bool online) async {
    network.online = online;
    network.changes.add(online);
    await tester.pumpAndSettle();
  }

  void expectOnline(WidgetTester tester) {
    expect(blockColor(tester), FidjuColors.green);
    expect(find.text(fr.serviceAvailableWaiting), findsOneWidget);
    expect(find.text(fr.serviceAvailableHint), findsOneWidget);
    expect(find.text(fr.serviceAvailableOffline), findsNothing);
    expect(find.byType(OfflineStrip), findsNothing);
    expect(find.byIcon(Icons.wifi_off_outlined), findsNothing);
  }

  void expectOffline(WidgetTester tester) {
    expect(blockColor(tester), gray);
    expect(find.text(fr.serviceAvailableTitle), findsOneWidget);
    expect(find.text(fr.serviceAvailableOffline), findsOneWidget);
    expect(find.text(fr.serviceAvailableWaiting), findsNothing);
    expect(find.text(fr.serviceAvailableHint), findsNothing);
    expect(find.byType(OfflineStrip), findsOneWidget);
    expect(find.text(fr.serviceOfflineBanner), findsOneWidget);
  }

  test('le texte de la conséquence est celui de la charte', () {
    expect(
      fr.serviceAvailableOffline,
      'Pas de réseau\u00a0: aucune nouvelle course pour le moment. La course hélée reste possible.',
    );
  });

  testWidgets('avec réseau : bloc vert, pas de bandeau', (tester) async {
    await pumpAvailable(tester, FakeNetworkStatus());

    expectOnline(tester);
  });

  testWidgets('sans réseau dès l’arrivée : bloc gris, icône jaune, bandeau', (tester) async {
    await pumpAvailable(tester, FakeNetworkStatus()..online = false);

    expectOffline(tester);
    final Finder blockIcon = find.byWidgetPredicate(
      (Widget w) => w is Icon && w.icon == Icons.wifi_off_outlined && w.size == 40,
    );
    expect(tester.widget<Icon>(blockIcon).color, FidjuColors.yellow);
    expect(tester.takeException(), isNull);
  });

  testWidgets('réseau perdu puis revenu : gris, puis vert sans bandeau', (tester) async {
    final FakeNetworkStatus network = FakeNetworkStatus();
    await pumpAvailable(tester, network);

    await signal(tester, network, false);
    expectOffline(tester);

    await signal(tester, network, true);
    expectOnline(tester);
  });

  testWidgets('état du réseau illisible : aucune coupure annoncée', (tester) async {
    await pumpAvailable(tester, FakeNetworkStatus()..error = StateError('illisible'));

    expectOnline(tester);
    expect(tester.takeException(), isNull);
  });

  testWidgets('bandeau au-dessus du panneau, touchable sur 48 dp au moins', (tester) async {
    await pumpAvailable(tester, FakeNetworkStatus()..online = false);

    final Rect strip = tester.getRect(find.byType(OfflineStrip));
    expect(strip.height, greaterThanOrEqualTo(48));
    expect(strip.bottom, lessThan(tester.getRect(find.text(fr.serviceAvailableTitle)).top));
    expect(find.text(fr.queueSee), findsOneWidget);
  });

  testWidgets('chauffeur, compteurs et « Fermer mon service » inchangés', (tester) async {
    await pumpAvailable(tester, FakeNetworkStatus()..online = false);

    expect(find.textContaining('service depuis'), findsOneWidget);
    expect(find.byType(DayCountersView), findsOneWidget);
    final Finder close = find.widgetWithText(ServiceButton, fr.serviceCloseShift);
    expect(tester.widget<ServiceButton>(close).onPressed, isNotNull);
  });

  testWidgets('« Course hélée » reste offerte sans réseau', (tester) async {
    final FakeHailedGateway hailed = FakeHailedGateway();
    await pumpAvailable(tester, FakeNetworkStatus()..online = false, hailed: hailed);

    final Finder button = find.widgetWithText(ServiceButton, fr.hailedButton);
    expect(tester.widget<ServiceButton>(button).onPressed, isNotNull);
    expect(tester.getSize(button).height, greaterThanOrEqualTo(96));
    await tester.tap(button);
    await tester.pumpAndSettle();

    expect(find.byType(HailedView), findsOneWidget);
    expect(hailed.created, hasLength(1));
  });

  testWidgets('texte à 130 % : texte et « Course hélée » atteignables, sans débordement', (tester) async {
    await pumpAvailable(tester, FakeNetworkStatus()..online = false, textScale: 1.3);

    expectOffline(tester);
    await tester.ensureVisible(find.text(fr.serviceAvailableOffline));
    expect(find.widgetWithText(ServiceButton, fr.hailedButton).hitTestable(), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  for (final double scale in <double>[1.0, 1.3]) {
    testWidgets('avec l’avis du signalement non envoyé, texte $scale : les deux lisibles', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus();
      final LostReportScenario s = LostReportScenario(tester);
      await s.start(textScale: scale, network: network);
      await s.openReport();
      await s.write();
      await s.offerArrives();
      await s.declineAndReturn();

      await signal(tester, network, false);

      expect(find.text(fr.lostReportNotSentTitle), findsOneWidget);
      expect(blockColor(tester), gray);
      expect(find.text(fr.serviceAvailableOffline), findsOneWidget);
      expect(find.byType(OfflineStrip), findsOneWidget);
      await tester.ensureVisible(find.text(fr.serviceAvailableOffline));
      await tester.ensureVisible(s.button(fr.lostReportDismiss));
      expect(tester.takeException(), isNull);
      await s.finish();
    });
  }
}
