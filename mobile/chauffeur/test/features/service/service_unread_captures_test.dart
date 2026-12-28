import 'dart:async';

import 'package:chauffeur/features/offer/offer_format.dart';
import 'package:chauffeur/features/payment/cash_gateway.dart';
import 'package:chauffeur/features/payment/wave_qr_gateway.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/widgets/service_button.dart';
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../payment/cash_fakes.dart' show FakeCashGateway, FakeNetworkStatus, pumpCash;
import '../payment/wave_qr_fakes.dart' show FakeWaveQrGateway, pumpWaveQr;
import '../queue/queue_fakes.dart' show FakeQueueGateway, cashAction, completeAction, pumpQueue;
import '../ride/ride_captures_test.dart' show capture, loadFonts;
import 'service_fakes.dart' show FakePlanningGateway, FakeShiftGateway, frTexts, pumpService;

/// Captures de l'accueil sans service lu (option B), de la relecture au retour du réseau et
/// des textes « partira seul dès que possible » des cartes gardées et de la file (téléphone
/// en portrait, 360 × 800 dp, sans bandeau de débogage, données fictives). Le réseau est
/// présent sur les cartes gardées : c'est le cas d'une panne du service de connexion.
///
/// Lancées seulement avec `--dart-define=FIDJU_CAPTURE=true` : sinon elles sont
/// ignorées. Le dossier est celui de l'action `captures-tests` du workflow
/// `mobile-outillage.yml`.
const String folder = '../../../../../docs/design/captures/2026-12-17-chauffeur-service-non-lu-app';

void main() {
  setUpAll(() async {
    await DakarTime.ensureInitialized();
    if (capture) await loadFonts();
  });

  final AppLocalizations fr = frTexts();
  const Key boundary = ValueKey<String>('capture');
  const NetworkUnavailable offline = NetworkUnavailable(NetworkFailure.unreachable);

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

  FakeShiftGateway unread() => FakeShiftGateway()..loadError = offline;
  // Sans réseau, le planning ne se lit pas non plus : jamais « Aucun créneau ».
  FakePlanningGateway unreadPlanning() => FakePlanningGateway()..loadError = offline;

  testWidgets('capture service non lu', (tester) async {
    await pumpService(tester, unread(), planning: unreadPlanning(), boundaryKey: boundary);
    await shoot(tester, '01-service-non-lu');
  }, skip: !capture);

  testWidgets('capture service non lu texte 130', (tester) async {
    await pumpService(tester, unread(), planning: unreadPlanning(), boundaryKey: boundary, textScale: 1.3);
    // Avec les vraies polices (la police de test, plus large, ferait défiler le corps) :
    // le vide de 32 dp sous le texte ne fait pas apparaître l'indice de défilement à 130 %.
    expect(find.byKey(const ValueKey<String>('scroll-hint')), findsNothing);
    await shoot(tester, '02-service-non-lu-texte-130');
  }, skip: !capture);

  testWidgets('capture service non lu texte 200', (tester) async {
    await pumpService(tester, unread(), planning: unreadPlanning(), boundaryKey: boundary, textScale: 2.0);
    // Preuve exacte, avec les vraies polices : « Actualiser » est visible sans défiler.
    expect(tester.getRect(find.widgetWithText(ServiceButton, fr.serviceRefresh)).bottom, lessThanOrEqualTo(800));
    await shoot(tester, '03-service-non-lu-texte-200');
  }, skip: !capture);

  testWidgets('capture lecture du service en cours', (tester) async {
    final FakeShiftGateway gateway = unread();
    await pumpService(tester, gateway, planning: unreadPlanning(), boundaryKey: boundary);
    final Completer<void> release = Completer<void>();
    gateway
      ..loadError = null
      ..loadGate = release;
    await tester.tap(find.widgetWithText(ServiceButton, fr.serviceRefresh));
    await tester.pump();
    await shoot(tester, '04-lecture-en-cours');
    release.complete();
    await tester.pumpAndSettle();
  }, skip: !capture);

  testWidgets('capture service relu au retour du réseau', (tester) async {
    final FakeNetworkStatus network = FakeNetworkStatus();
    final FakeShiftGateway gateway = unread();
    final FakePlanningGateway planning = unreadPlanning();
    await pumpService(tester, gateway, planning: planning, boundaryKey: boundary, network: network);
    gateway.loadError = null;
    planning.loadError = null;
    network.changes.add(true);
    await tester.pumpAndSettle();
    await shoot(tester, '05-service-relu');
  }, skip: !capture);

  testWidgets('capture espèces gardées, réseau présent', (tester) async {
    final FakeCashGateway cash = FakeCashGateway()..answer = (String _, int _) => const CashQueued('k1');
    await pumpCash(tester, cash, boundaryKey: boundary);
    await tester.tap(
      find.widgetWithText(RideButton, fr.cashConfirm(fr.offerAmountValue(formatXof(500)))),
    );
    await tester.pumpAndSettle();
    await shoot(tester, '06-especes-gardees');
  }, skip: !capture);

  testWidgets('capture Wave gardé, réseau présent', (tester) async {
    final FakeWaveQrGateway waveQr = FakeWaveQrGateway()..answer = (String _, int _) => const WaveQrQueued('k1');
    await pumpWaveQr(tester, waveQr, boundaryKey: boundary);
    await tester.tap(find.widgetWithText(RideButton, fr.waveQrDeclare));
    await tester.pumpAndSettle();
    await shoot(tester, '07-wave-garde');
  }, skip: !capture);

  testWidgets('capture actions en attente', (tester) async {
    await pumpQueue(
      tester,
      FakeQueueGateway(<OutboxPendingAction>[completeAction(), cashAction()]),
      boundaryKey: boundary,
    );
    await shoot(tester, '08-actions-en-attente');
  }, skip: !capture);
}
