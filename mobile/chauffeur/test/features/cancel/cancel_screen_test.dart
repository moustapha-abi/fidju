import 'dart:async';

import 'package:chauffeur/features/cancel/cancel_controller.dart';
import 'package:chauffeur/features/cancel/cancel_gateway.dart';
import 'package:chauffeur/features/cancel/cancel_screen.dart';
import 'package:chauffeur/features/ride/ride_models.dart';
import 'package:chauffeur/features/ride/widgets/ride_button.dart';
import 'package:chauffeur/features/service/widgets/service_scaffold.dart' show HintedScroll;
import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../ride/ride_captures_test.dart' show loadFonts;
import 'cancel_fakes.dart';

void main() {
  final AppLocalizations fr = frTexts();

  late FakeCancelGateway gateway;

  // Police Outfit chargée, comme dans les captures : sans elle, le texte de test (Ahem) est
  // bien plus large que le vrai et les mesures de hauteur ne correspondent pas à l'écran.
  setUpAll(loadFonts);

  setUp(() => gateway = FakeCancelGateway());

  Finder button(String label) => find.widgetWithText(RideButton, label);
  Finder field() => find.byType(TextField);

  bool isActive(WidgetTester tester, String label) =>
      tester.widget<RideButton>(button(label)).onPressed != null;

  /// Le bouton est entièrement dans l'écran de 360 × 800, sans défilement.
  void expectVisibleWithoutScrolling(WidgetTester tester, Finder finder, {double minHeight = 48}) {
    final Rect rect = tester.getRect(finder);
    expect(rect.top, greaterThanOrEqualTo(0));
    expect(rect.bottom, lessThanOrEqualTo(800));
    expect(rect.left, greaterThanOrEqualTo(0));
    expect(rect.right, lessThanOrEqualTo(360));
    expect(rect.height, greaterThanOrEqualTo(minHeight));
  }

  Future<void> type(WidgetTester tester, String text) async {
    await tester.enterText(field(), text);
    await tester.pump();
  }

  group('écran de saisie', () {
    testWidgets('« Vers le passager » : statut, lieu, passager, champ du motif et compteur', (tester) async {
      await pumpCancel(tester, gateway);

      expect(find.byType(CancelScreen), findsOneWidget);
      expect(find.text(fr.rideStatusToPassenger), findsOneWidget);
      expect(find.text(fr.ridePickupTitle), findsOneWidget);
      expect(find.text('Boucotte, près de la pharmacie'), findsOneWidget);
      expect(find.text(fr.ridePassenger('Awa')), findsOneWidget);
      expect(find.text(fr.cancelTitle), findsOneWidget);
      expect(find.text(fr.cancelReasonLabel), findsOneWidget);
      expect(find.text(fr.cancelReasonPlaceholder), findsOneWidget);
      expect(find.text(fr.cancelCounter(0)), findsOneWidget);
      expect(find.text('0 / 500 caractères'), findsOneWidget);
      expect(find.text(fr.cancelReasonEmpty), findsOneWidget);
      expect(find.text(fr.cancelOfflineReason), findsNothing);
      expect(gateway.calls, isEmpty);
    });

    testWidgets('motif vide : « Confirmer l\'annulation » est inactif, « Revenir » est actif', (tester) async {
      await pumpCancel(tester, gateway);

      expect(isActive(tester, fr.cancelConfirm), isFalse);
      expect(isActive(tester, fr.cancelBack), isTrue);
      await tester.tap(button(fr.cancelConfirm));
      await tester.pumpAndSettle();
      expect(gateway.calls, isEmpty);
      expect(find.byType(CancelScreen), findsOneWidget);
    });

    testWidgets('motif saisi : le bouton devient actif, le compteur suit, le texte le dit', (tester) async {
      await pumpCancel(tester, gateway);

      await type(tester, demoReason);

      expect(isActive(tester, fr.cancelConfirm), isTrue);
      expect(find.text(fr.cancelCounter(demoReason.length)), findsOneWidget);
      expect(find.text(fr.cancelReady), findsOneWidget);
      expect(find.text(fr.cancelReasonEmpty), findsNothing);
    });

    testWidgets('motif fait seulement d\'espaces : bouton inactif, comme vide', (tester) async {
      await pumpCancel(tester, gateway);

      await type(tester, '     ');

      expect(isActive(tester, fr.cancelConfirm), isFalse);
      expect(find.text(fr.cancelReasonEmpty), findsOneWidget);
      expect(find.text(fr.cancelCounter(5)), findsOneWidget);
    });

    testWidgets('motif effacé : le bouton redevient inactif', (tester) async {
      await pumpCancel(tester, gateway);
      await type(tester, demoReason);

      await type(tester, '');

      expect(isActive(tester, fr.cancelConfirm), isFalse);
      expect(find.text(fr.cancelReasonEmpty), findsOneWidget);
    });

    testWidgets('500 caractères au plus : un texte collé plus long est coupé', (tester) async {
      await pumpCancel(tester, gateway);

      await type(tester, 'a' * 600);

      expect(find.text(fr.cancelCounter(500)), findsOneWidget);
      expect(tester.widget<TextField>(field()).controller!.text.length, 500);
    });

    testWidgets('« Passager absent : annuler » ouvre le même écran, statut « Sur place »', (tester) async {
      await pumpCancel(tester, gateway, ride: demoRide(status: RideStatus.onSite));

      expect(find.text(fr.rideStatusOnSite), findsOneWidget);
      expect(find.text(fr.rideStatusToPassenger), findsNothing);
      expect(find.text(fr.cancelTitle), findsOneWidget);
      expect(button(fr.cancelConfirm), findsOneWidget);
      expect(button(fr.cancelBack), findsOneWidget);
    });

    testWidgets('lieu et passager inconnus : aucun texte inventé', (tester) async {
      await pumpCancel(tester, gateway, ride: demoRide(name: null, label: null));

      expect(find.text(fr.ridePickupUnknown), findsOneWidget);
      expect(find.textContaining('Passager'), findsNothing);
    });
  });

  group('boutons : tailles et visibilité à 360 × 800 dp', () {
    for (final double scale in <double>[1.0, 1.3]) {
      testWidgets('texte à ${(scale * 100).round()} % : les deux boutons restent visibles sans défiler', (tester) async {
        await pumpCancel(tester, gateway, textScale: scale);
        await type(tester, demoReason);

        expectVisibleWithoutScrolling(tester, button(fr.cancelConfirm), minHeight: 72);
        expectVisibleWithoutScrolling(tester, button(fr.cancelBack), minHeight: 64);
        expect(tester.takeException(), isNull);
      });
    }

    testWidgets('« Confirmer » est jaune, jamais rouge, à 72 dp ; « Revenir » fait 64 dp', (tester) async {
      await pumpCancel(tester, gateway);
      await type(tester, demoReason);

      final TextButton confirm = tester.widget<TextButton>(
        find.descendant(of: button(fr.cancelConfirm), matching: find.byType(TextButton)),
      );
      final Color? background = confirm.style?.backgroundColor?.resolve(<WidgetState>{});
      expect(background, const Color(0xFFF6C21C));
      expect(background, isNot(const Color(0xFFB42318)));
      expect(tester.getSize(button(fr.cancelConfirm)).height, greaterThanOrEqualTo(72));
      expect(tester.getSize(button(fr.cancelBack)).height, greaterThanOrEqualTo(64));
    });

    testWidgets('le champ du motif et les boutons font au moins 48 dp', (tester) async {
      await pumpCancel(tester, gateway);

      expect(tester.getSize(field()).height, greaterThanOrEqualTo(48));
      expect(tester.getSize(button(fr.cancelConfirm)).height, greaterThanOrEqualTo(48));
      expect(tester.getSize(button(fr.cancelBack)).height, greaterThanOrEqualTo(48));
    });

    testWidgets('le champ porte un libellé accessible', (tester) async {
      final SemanticsHandle handle = tester.ensureSemantics();
      await pumpCancel(tester, gateway);

      expect(find.bySemanticsLabel(fr.cancelReasonLabel), findsWidgets);
      handle.dispose();
    });
  });

  group('« Confirmer l\'annulation »', () {
    testWidgets('envoie le motif, ferme l\'écran et prévient l\'appelant', (tester) async {
      final List<String> cancelled = <String>[];
      final ProviderContainer container = await pumpCancel(
        tester,
        gateway,
        cancelledCalls: cancelled,
      );
      await type(tester, demoReason);

      await tester.tap(button(fr.cancelConfirm));
      await tester.pumpAndSettle();
      await tester.pump();

      expect(gateway.calls, hasLength(1));
      expect(gateway.calls.single.reason, demoReason);
      expect(find.byType(CancelScreen), findsNothing);
      expect(cancelled, <String>['annulée']);
      expect(container.read(cancelControllerProvider).reason, '');
      expect(container.read(cancelControllerProvider).rideId, isNull);
    });

    testWidgets('envoi en cours : bouton occupé et inactif, champ et retour inactifs', (tester) async {
      gateway.gate = Completer<void>();
      await pumpCancel(tester, gateway);
      await type(tester, demoReason);

      await tester.tap(button(fr.cancelConfirm));
      await tester.pump(const Duration(milliseconds: 100));

      expect(button(fr.cancelConfirmSending), findsOneWidget);
      expect(isActive(tester, fr.cancelConfirmSending), isFalse);
      expect(isActive(tester, fr.cancelBack), isFalse);
      expect(tester.widget<TextField>(field()).enabled, isFalse);
      // Un second toucher ne renvoie rien.
      await tester.tap(button(fr.cancelConfirmSending));
      await tester.pump();
      expect(gateway.calls, hasLength(1));

      gateway.gate!.complete();
      await tester.pumpAndSettle();
      expect(find.byType(CancelScreen), findsNothing);
    });

    testWidgets('409 : « Annulation impossible » et « Revenir à la course »', (tester) async {
      final List<String> cancelled = <String>[];
      gateway.results.add(const CancelNotCancellable(traceId: 'DEMO-TRACE-0042'));
      await pumpCancel(tester, gateway, cancelledCalls: cancelled);
      await type(tester, demoReason);

      await tester.tap(button(fr.cancelConfirm));
      await tester.pumpAndSettle();

      expect(find.text(fr.cancelRefusedTitle), findsOneWidget);
      expect(find.text(fr.cancelRefusedText), findsOneWidget);
      expect(find.text(fr.cancelRefusedNext), findsOneWidget);
      expect(find.text(fr.cancelConfirm), findsNothing);
      expect(find.text(demoReason), findsNothing, reason: 'le motif n\'est plus montré');

      await tester.tap(find.text(fr.cancelBack));
      await tester.pumpAndSettle();
      expect(find.byType(CancelScreen), findsNothing);
      expect(cancelled, isEmpty, reason: 'rien n\'a été annulé');
    });

    testWidgets('autre refus : le motif reste, l\'écran dit pourquoi', (tester) async {
      gateway.results.add(const CancelRefused(CancelFailure.notFound, traceId: 'T-404'));
      await pumpCancel(tester, gateway);
      await type(tester, demoReason);

      await tester.tap(button(fr.cancelConfirm));
      await tester.pumpAndSettle();

      expect(find.byType(CancelScreen), findsOneWidget);
      expect(find.text(fr.rideFailureNotFound), findsOneWidget);
      expect(find.text(fr.rideTrace('T-404')), findsOneWidget);
      expect(find.text(demoReason), findsOneWidget);
      expect(isActive(tester, fr.cancelConfirm), isTrue);
    });

    testWidgets('panne passagère : texte de renvoi ; même clé au second toucher', (tester) async {
      gateway.results.add(const CancelRetry(offline: false, failure: CancelFailure.serverBusy));
      await pumpCancel(tester, gateway);
      await type(tester, demoReason);

      await tester.tap(button(fr.cancelConfirm));
      await tester.pumpAndSettle();
      expect(find.text(fr.cancelFailureBusy), findsOneWidget);

      await tester.tap(button(fr.cancelConfirm));
      await tester.pumpAndSettle();

      expect(gateway.calls, hasLength(2));
      expect(gateway.calls[1].key, gateway.calls[0].key);
      expect(find.byType(CancelScreen), findsNothing);
    });

    testWidgets('coupure pendant l\'envoi : « pas confirmée », jamais « le passager n\'est pas prévenu »', (tester) async {
      gateway.results.add(const CancelRetry(offline: true));
      await pumpCancel(tester, gateway);
      await type(tester, demoReason);

      await tester.tap(button(fr.cancelConfirm));
      await tester.pumpAndSettle();

      expect(find.text(fr.cancelOfflineUncertain), findsOneWidget);
      expect(find.text(fr.cancelOfflineReason), findsNothing);
    });
  });

  group('annulation non confirmée et indice de défilement', () {
    Finder hint() => find.byKey(const ValueKey<String>('scroll-hint'));

    ScrollableState bodyScroller(WidgetTester tester) => tester.state<ScrollableState>(
      find.descendant(of: find.byType(HintedScroll), matching: find.byType(Scrollable)).first,
    );

    testWidgets('motif verrouillé puis retour du réseau : « cœur occupé », jamais « le passager sera prévenu »', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus();
      gateway.results.add(const CancelRetry(offline: true));
      await pumpCancel(tester, gateway, network: network);
      await type(tester, demoReason);
      await tester.tap(button(fr.cancelConfirm));
      await tester.pumpAndSettle();
      expect(find.text(fr.cancelOfflineUncertain), findsOneWidget);

      network.online = true;
      network.changes.add(true);
      await tester.runAsync(() => Future<void>.delayed(Duration.zero));
      await tester.pumpAndSettle();

      expect(find.text(fr.cancelOfflineUncertain), findsNothing);
      expect(find.text(fr.cancelFailureBusy), findsOneWidget);
      expect(find.text(fr.cancelReady), findsNothing);
      expect(find.byIcon(Icons.error_outline), findsOneWidget);
      expect(tester.widget<TextField>(field()).enabled, isFalse, reason: 'le motif reste verrouillé');
    });

    testWidgets('motif vide, puis motif prêt jamais envoyé : textes inchangés', (tester) async {
      await pumpCancel(tester, gateway);
      expect(find.text(fr.cancelReasonEmpty), findsOneWidget);
      await type(tester, demoReason);
      expect(find.text(fr.cancelReady), findsOneWidget);
      expect(find.text(fr.cancelFailureBusy), findsNothing);
    });

    testWidgets('sans réseau : texte « sans réseau » inchangé', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpCancel(tester, gateway, network: network);
      await type(tester, demoReason);
      expect(find.text(fr.cancelOfflineReason), findsOneWidget);
      expect(find.text(fr.cancelFailureBusy), findsNothing);
    });

    testWidgets('texte à 200 % sans réseau : l\'indice s\'affiche, puis disparaît en fin de corps', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpCancel(tester, gateway, network: network, textScale: 2.0);
      await type(tester, demoReason);
      final ScrollableState scroller = bodyScroller(tester);
      expect(scroller.position.maxScrollExtent, greaterThan(0));
      expect(hint(), findsOneWidget);

      scroller.position.jumpTo(scroller.position.maxScrollExtent);
      await tester.pump();
      await tester.pump();
      expect(hint(), findsNothing);
    });

    testWidgets('texte à 100 % sans réseau : le corps défile et l\'indice est affiché', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpCancel(tester, gateway, network: network);
      await type(tester, demoReason);
      expect(bodyScroller(tester).position.maxScrollExtent, greaterThan(1));
      expect(hint(), findsOneWidget);
    });
  });

  group('« Revenir à la course »', () {
    testWidgets('ferme l\'écran sans rien annuler ni envoyer, et vide le motif', (tester) async {
      final List<String> cancelled = <String>[];
      final ProviderContainer container = await pumpCancel(
        tester,
        gateway,
        cancelledCalls: cancelled,
      );
      await type(tester, demoReason);

      await tester.tap(button(fr.cancelBack));
      await tester.pumpAndSettle();
      await tester.pump();

      expect(find.byType(CancelScreen), findsNothing);
      expect(gateway.calls, isEmpty);
      expect(cancelled, isEmpty);
      expect(container.read(cancelControllerProvider).reason, '');
      expect(container.read(cancelControllerProvider).rideId, isNull);
    });

    testWidgets('rouvrir l\'écran ne remontre jamais le motif précédent', (tester) async {
      await pumpCancel(tester, gateway);
      await type(tester, demoReason);
      await tester.tap(button(fr.cancelBack));
      await tester.pumpAndSettle();
      await tester.pump();

      await tester.tap(find.text('lanceur-de-test'));
      await tester.pumpAndSettle();

      expect(tester.widget<TextField>(field()).controller!.text, '');
      expect(isActive(tester, fr.cancelConfirm), isFalse);
    });
  });

  group('sans réseau', () {
    testWidgets('bouton inactif, texte du design, aucun envoi, rien d\'annoncé comme envoyé', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpCancel(tester, gateway, network: network);

      await type(tester, demoReason);

      expect(find.text(fr.cancelOfflineBanner), findsOneWidget);
      expect(find.text(fr.cancelOfflineReason), findsOneWidget);
      expect(
        fr.cancelOfflineReason,
        contains('Elle n’est pas gardée sur le téléphone, et le passager n’est pas prévenu.'),
      );
      expect(find.text(fr.cancelReady), findsNothing);
      expect(isActive(tester, fr.cancelConfirm), isFalse);
      await tester.tap(button(fr.cancelConfirm));
      await tester.pumpAndSettle();
      expect(gateway.calls, isEmpty);
      // Jamais « Actions en attente d'envoi » ni « sera envoyée au retour du réseau ».
      expect(find.text(fr.rideOfflineBanner), findsNothing);
      expect(find.text(fr.queueSee), findsNothing);
      // « Revenir à la course » reste possible.
      expect(isActive(tester, fr.cancelBack), isTrue);
    });

    testWidgets('retour du réseau : le bouton redevient actif', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpCancel(tester, gateway, network: network);
      await type(tester, demoReason);
      expect(isActive(tester, fr.cancelConfirm), isFalse);

      network.online = true;
      network.changes.add(true);
      await tester.runAsync(() => Future<void>.delayed(Duration.zero));
      await tester.pump();

      expect(find.text(fr.cancelOfflineReason), findsNothing);
      expect(find.text(fr.cancelOfflineBanner), findsNothing);
      expect(isActive(tester, fr.cancelConfirm), isTrue);
    });

    testWidgets('texte à 130 % : boutons visibles sans défiler', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpCancel(tester, gateway, network: network, textScale: 1.3);

      expectVisibleWithoutScrolling(tester, button(fr.cancelConfirm), minHeight: 72);
      expectVisibleWithoutScrolling(tester, button(fr.cancelBack), minHeight: 64);
      expect(tester.takeException(), isNull);
    });

    for (final double scale in <double>[1.0, 1.3]) {
      testWidgets('texte à ${(scale * 100).round()} % : la raison sans réseau est lisible en entier au-dessus du bouton', (tester) async {
        final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
        await pumpCancel(tester, gateway, network: network, textScale: scale);
        await type(tester, demoReason);

        final Rect reason = tester.getRect(find.text(fr.cancelOfflineReason));
        final Rect confirm = tester.getRect(button(fr.cancelConfirm));
        expect(reason.top, greaterThanOrEqualTo(0));
        expect(reason.bottom, lessThanOrEqualTo(confirm.top));
        expect(tester.takeException(), isNull);
      });
    }

    testWidgets('texte à 200 % sans réseau : boutons visibles sans défiler, raison entière après défilement du corps', (tester) async {
      final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
      await pumpCancel(tester, gateway, network: network, textScale: 2.0);
      await type(tester, demoReason);

      expectVisibleWithoutScrolling(tester, button(fr.cancelConfirm), minHeight: 72);
      expectVisibleWithoutScrolling(tester, button(fr.cancelBack), minHeight: 64);
      // À 200 %, la raison est plus haute que la zone visible du corps : elle se
      // lit en défilant. Son début s'affiche sous le bandeau, sa fin au-dessus
      // des boutons fixés.
      final Finder reasonText = find.text(fr.cancelOfflineReason);
      await Scrollable.ensureVisible(tester.element(reasonText));
      await tester.pumpAndSettle();
      expect(tester.getRect(reasonText).top, greaterThanOrEqualTo(0));
      await Scrollable.ensureVisible(tester.element(reasonText), alignment: 1.0);
      await tester.pumpAndSettle();
      expect(
        tester.getRect(reasonText).bottom,
        lessThanOrEqualTo(tester.getRect(button(fr.cancelConfirm)).top),
      );
      expect(tester.takeException(), isNull);
    });

    testWidgets('texte à 200 % : un message d\'échec défile avec le corps, boutons visibles', (tester) async {
      gateway.results.add(const CancelRetry(offline: false, failure: CancelFailure.serverBusy));
      await pumpCancel(tester, gateway, textScale: 2.0);
      await type(tester, demoReason);

      await tester.tap(button(fr.cancelConfirm));
      await tester.pumpAndSettle();

      expectVisibleWithoutScrolling(tester, button(fr.cancelConfirm), minHeight: 72);
      expectVisibleWithoutScrolling(tester, button(fr.cancelBack), minHeight: 64);
      await tester.ensureVisible(find.text(fr.cancelFailureBusy));
      await tester.pumpAndSettle();
      final Rect failure = tester.getRect(find.text(fr.cancelFailureBusy));
      expect(failure.top, greaterThanOrEqualTo(0));
      expect(failure.bottom, lessThanOrEqualTo(tester.getRect(button(fr.cancelConfirm)).top));
      expect(tester.takeException(), isNull);
    });
  });
}
