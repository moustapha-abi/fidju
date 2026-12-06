import 'package:chauffeur/features/service/widgets/offline_strip.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/features/service/widgets/service_scaffold.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show capture, loadFonts;
import 'queue_fakes.dart';

/// Captures de l'écran « En attente d'envoi » et du bandeau « Hors réseau » touchable
/// (téléphone en portrait, 360 × 800 dp, sans bandeau de débogage, données fictives).
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`.
const String folder = '../../../../../docs/design/captures/2026-12-06-chauffeur-file-attente-envoi';

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');

  Finder service(String label) => find.widgetWithText(ServiceButton, label);

  Future<void> shoot(WidgetTester tester, String name) async {
    await tester.runAsync(() async {
      final BuildContext context = tester.element(find.byKey(boundary));
      await precacheImage(
        const AssetImage('assets/logo/logo-fidju-sans-slogan.png', package: 'fidju_shared'),
        context,
      );
    });
    await tester.pump();
    expect(tester.takeException(), isNull);
    await expectLater(find.byKey(boundary), matchesGoldenFile('$folder/$name.png'));
  }

  FakeQueueGateway twoActions() =>
      FakeQueueGateway(<OutboxPendingAction>[completeAction(), cashAction()]);

  testWidgets('capture bandeau hors réseau avec « Voir »', (tester) async {
    usePhonePortrait(tester);
    await tester.pumpWidget(
      RepaintBoundary(
        key: boundary,
        child: MaterialApp(
          debugShowCheckedModeBanner: false,
          theme: FidjuTheme.light(tablet: true),
          locale: const Locale('fr'),
          supportedLocales: AppLocalizations.supportedLocales,
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          home: ServiceScaffold(
            vehicleTitle: fr.serviceHeaderVehicleFleet('02'),
            vehicleSubtitle: 'AA-0002-ZG',
            banner: OfflineStrip(
              message: fr.serviceOfflineBanner,
              onSee: () {},
              seeLabel: fr.queueSee,
            ),
            body: const SizedBox.shrink(),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    await shoot(tester, '01-bandeau-hors-reseau-voir');
  }, skip: !capture);

  testWidgets('capture en attente d’envoi', (tester) async {
    await pumpQueue(tester, twoActions(), boundaryKey: boundary);
    await shoot(tester, '02-en-attente-d-envoi');
  }, skip: !capture);

  testWidgets('capture toujours pas de réseau', (tester) async {
    final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
    await pumpQueue(tester, twoActions(), network: network, boundaryKey: boundary);
    await tester.tap(service(fr.queueRetry));
    await tester.pumpAndSettle();
    await shoot(tester, '03-toujours-pas-de-reseau');
  }, skip: !capture);

  testWidgets('capture tout est envoyé', (tester) async {
    final FakeQueueGateway gateway = twoActions();
    await pumpQueue(tester, gateway, boundaryKey: boundary);
    gateway.deliverAll();
    await tester.pumpAndSettle();
    await shoot(tester, '04-tout-est-envoye');
  }, skip: !capture);

  testWidgets('capture tout est envoyé depuis une course', (tester) async {
    final FakeQueueGateway gateway = twoActions();
    await pumpQueue(tester, gateway, fromRide: true, boundaryKey: boundary);
    gateway.deliverAll();
    await tester.pumpAndSettle();
    await shoot(tester, '05-tout-est-envoye-retour-course');
  }, skip: !capture);

  testWidgets('capture une action refusée au renvoi', (tester) async {
    final FakeQueueGateway gateway = twoActions();
    await pumpQueue(tester, gateway, boundaryKey: boundary);
    gateway.deliver('k-complete');
    gateway.deliver('k-cash', refused: true);
    await tester.pumpAndSettle();
    await shoot(tester, '06-action-refusee');
  }, skip: !capture);

  testWidgets('capture en attente d’envoi texte 130', (tester) async {
    await pumpQueue(tester, twoActions(), textScale: 1.3, boundaryKey: boundary);
    await shoot(tester, '07-en-attente-d-envoi-texte-130');
  }, skip: !capture);

  testWidgets('capture six actions de types différents', (tester) async {
    final List<OutboxPendingAction> actions = <OutboxPendingAction>[
      OutboxPendingAction(
        idempotencyKey: 'a1',
        method: 'POST',
        path: '/api/v1/rides/r-1/arrive',
        createdAt: DateTime.utc(2026, 12, 6, 9, 50),
      ),
      OutboxPendingAction(
        idempotencyKey: 'a2',
        method: 'POST',
        path: '/api/v1/rides/r-1/start',
        createdAt: DateTime.utc(2026, 12, 6, 9, 52),
      ),
      completeAction(key: 'a3'),
      cashAction(key: 'a4'),
      OutboxPendingAction(
        idempotencyKey: 'a5',
        method: 'POST',
        path: '/api/v1/driver/hailed-rides',
        createdAt: DateTime.utc(2026, 12, 6, 10, 20),
      ),
      OutboxPendingAction(
        idempotencyKey: 'a6',
        method: 'POST',
        path: '/api/v1/driver/shifts/s-1/close',
        createdAt: DateTime.utc(2026, 12, 6, 10, 41),
      ),
    ];
    await pumpQueue(tester, FakeQueueGateway(actions), boundaryKey: boundary);
    await shoot(tester, '08-six-actions');
  }, skip: !capture);

  testWidgets('capture ligne refusée à texte 130', (tester) async {
    final FakeQueueGateway gateway = FakeQueueGateway(<OutboxPendingAction>[cashAction()]);
    await pumpQueue(tester, gateway, textScale: 1.3, boundaryKey: boundary);
    gateway.deliver('k-cash', refused: true);
    await tester.pumpAndSettle();
    await shoot(tester, '09-ligne-refusee-texte-130');
  }, skip: !capture);

  testWidgets('capture six actions texte 130', (tester) async {
    final List<OutboxPendingAction> actions = <OutboxPendingAction>[
      completeAction(key: 'b1'),
      cashAction(key: 'b2'),
      cashAction(key: 'b3', amountXof: 1500),
      completeAction(key: 'b4'),
      cashAction(key: 'b5'),
      completeAction(key: 'b6'),
    ];
    await pumpQueue(tester, FakeQueueGateway(actions), textScale: 1.3, boundaryKey: boundary);
    await shoot(tester, '10-six-actions-texte-130');
  }, skip: !capture);
}
