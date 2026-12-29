import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/ride/order/order_controller.dart';
import 'package:passager/features/share/share_controller.dart';
import 'package:passager/features/share/share_gateway.dart';
import 'package:passager/features/share/share_state.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../ride/tracking/support.dart';
import 'share_fakes.dart';

void main() {
  late FakeShareGateway gateway;
  late AppLocalizations fr;

  setUp(() {
    gateway = FakeShareGateway();
    fr = frTexts();
  });

  group('porte du suivi', () {
    for (final String status in <String>['ACCEPTEE', 'SUR_PLACE', 'EN_COURSE']) {
      testWidgets('$status : « Partager mon trajet » à gauche d\'« Alerte », 48 dp au moins', (
        WidgetTester tester,
      ) async {
        await pumpShareTracking(tester, gateway: gateway, status: status);
        expect(find.text(fr.shareTitle), findsOneWidget);
        final Rect share = tester.getRect(find.byKey(shareDoorKey));
        final Rect alert = tester.getRect(find.byKey(const ValueKey<String>('tracking-alert')));
        expect(share.height, greaterThanOrEqualTo(48));
        expect(share.right, lessThan(alert.left));
        expect(share.top, alert.top);
      });
    }

    for (final String status in <String>['RECHERCHE', 'TERMINEE', 'ANNULEE']) {
      testWidgets('absente en $status', (WidgetTester tester) async {
        await pumpShareTracking(tester, gateway: gateway, status: status);
        expect(find.byKey(shareDoorKey), findsNothing);
      });
    }
  });

  testWidgets('le choix dit ce que verra le proche, sans rien envoyer', (
    WidgetTester tester,
  ) async {
    await pumpShareTracking(tester, gateway: gateway);
    await tapKey(tester, shareDoorKey);
    for (final String text in <String>[
      fr.shareSeenTitle,
      fr.shareSeenPosition,
      fr.shareNoPhone,
      fr.shareAnyoneWithLink,
      fr.shareDuration,
    ]) {
      expect(find.text(text), findsOneWidget);
    }
    expect(gateway.sent, isEmpty);
  });

  testWidgets('bouton inactif avec sa raison, puis « SMS envoyé » et retour au suivi', (
    WidgetTester tester,
  ) async {
    await pumpShareTracking(tester, gateway: gateway);
    await openNumber(tester, phone: null);
    expect(statusText(tester), fr.shareNumberEmpty);
    expect(isActive(tester, sendKey), isFalse);
    await tester.enterText(find.byKey(phoneKey), typedPhone);
    await pumpFrames(tester);
    expect(statusText(tester), fr.shareNumberReady);
    expect(find.text(fr.shareSmsPreview), findsOneWidget);
    await tapKey(tester, sendKey);
    expect(find.text(fr.shareSentTitle), findsOneWidget);
    expect(
      find.text(fr.shareSentText('+221\u00a077\u00a0000\u00a000\u00a021')),
      findsOneWidget,
    );
    await tapKey(tester, backToTrackingKey);
    expect(find.byKey(shareDoorKey), findsOneWidget);
    // Numéro non gardé après l'envoi.
    await openNumber(tester, phone: null);
    expect(statusText(tester), fr.shareNumberEmpty);
  });

  for (final double scale in <double>[1, 2]) {
    testWidgets('sous le champ, numéro non gardé : texte affiché à ${(scale * 100).round()} %', (
      WidgetTester tester,
    ) async {
      await pumpShareTracking(tester, gateway: gateway, textScale: scale);
      await openNumber(tester, phone: null);
      expect(find.text(fr.shareNumberNotKept), findsOneWidget);
      expect(
        tester.getRect(find.text(fr.shareNumberNotKept)).top,
        greaterThanOrEqualTo(tester.getRect(find.byKey(phoneKey)).bottom),
      );
      expect(tester.takeException(), isNull);
    });
  }

  testWidgets('envoi en cours : champ et boutons verrouillés', (WidgetTester tester) async {
    gateway.gate = Completer<void>();
    await pumpShareTracking(tester, gateway: gateway);
    await openNumber(tester);
    await tapKey(tester, sendKey);
    expect(statusText(tester), fr.shareSending);
    expect(isActive(tester, sendKey), isFalse);
    expect(isActive(tester, backToTrackingKey), isFalse);
    expect(tester.widget<TextField>(find.byKey(phoneKey)).readOnly, isTrue);
    gateway.gate!.complete();
    await pumpFrames(tester);
  });

  testWidgets('réponse perdue puis réessai en échec : doute gardé, aussi après le suivi', (
    WidgetTester tester,
  ) async {
    gateway.answer = () => const ShareUnconfirmed();
    await pumpShareTracking(tester, gateway: gateway);
    await openNumber(tester);
    await tapKey(tester, sendKey);
    expect(statusText(tester), fr.shareDoubt);
    expect(find.text(fr.shareRetry), findsOneWidget);
    expect(tester.widget<TextField>(find.byKey(phoneKey)).readOnly, isTrue);
    gateway.answer = () => const ShareServerError();
    await tapKey(tester, sendKey);
    expect(statusText(tester), fr.shareDoubtRetryFailed);
    await tapKey(tester, backToTrackingKey);
    await openNumber(tester, phone: null);
    expect(statusText(tester), fr.shareDoubt);
    expect(tester.widget<TextField>(find.byKey(phoneKey)).controller!.text, typedPhone);
    expect(gateway.sent.map(((String, String, String) s) => s.$3).toSet(), hasLength(1));
  });

  testWidgets('SMS non parti : texte propre à l\'écran et retour au suivi', (
    WidgetTester tester,
  ) async {
    gateway.answer = () => const ShareCreated(smsSent: false, url: linkUrl);
    await pumpShareTracking(tester, gateway: gateway);
    await openNumber(tester);
    await tapKey(tester, sendKey);
    expect(find.text(fr.shareNotSentTitle), findsOneWidget);
    expect(find.text(fr.shareNotSentText), findsOneWidget);
    await tapKey(tester, backToTrackingKey);
    expect(find.byKey(shareDoorKey), findsOneWidget);
  });

  for (final bool home in <bool>[false, true]) {
    testWidgets(
      home
          ? 'doute puis « Retour à l\'accueil » : numéro et doute oubliés'
          : 'doute puis course terminée au suivi : numéro et doute oubliés',
      (WidgetTester tester) async {
        gateway.answer = () => const ShareUnconfirmed();
        final TrackingBackend backend = TrackingBackend()
          ..rideScript.add(
            trackedRideJson(driver: driverJson(), vehicle: vehicleJson()),
          );
        final ProviderContainer container = await pumpShareTracking(
          tester,
          gateway: gateway,
          backend: backend,
        );
        await openNumber(tester);
        await tapKey(tester, sendKey);
        await tapKey(tester, backToTrackingKey);
        expect(container.read(shareControllerProvider).doubt, isTrue);
        if (home) {
          container.read(orderProvider.notifier).finish();
        } else {
          backend.rideScript
            ..clear()
            ..add(trackedRideJson(status: 'TERMINEE', revision: 3));
          await elapse(tester, pollInterval);
        }
        await pumpFrames(tester);
        final ShareState state = container.read(shareControllerProvider);
        expect(state.rideId, isNull);
        expect(state.phone, isEmpty);
        expect(state.doubt, isFalse);
      },
    );
  }

  testWidgets('sans réseau : rien ne part et le texte le dit', (WidgetTester tester) async {
    final FakeNetworkStatus network = FakeNetworkStatus()..online = false;
    await pumpShareTracking(tester, gateway: gateway, network: network);
    await tapKey(tester, shareDoorKey);
    expect(find.byKey(const ValueKey<String>('share-offline')), findsOneWidget);
    expect(statusText(tester), fr.shareOffline);
    expect(isActive(tester, bySmsKey), isFalse);
    expect(gateway.sent, isEmpty);
  });

  testWidgets('erreur et trop de demandes', (WidgetTester tester) async {
    gateway.answer = () => const ShareServerError();
    await pumpShareTracking(tester, gateway: gateway);
    await openNumber(tester);
    await tapKey(tester, sendKey);
    expect(statusText(tester), fr.shareSmsFailed);
    expect(isActive(tester, sendKey), isTrue);
    gateway.answer = () => const ShareRateLimited();
    await tapKey(tester, sendKey);
    expect(statusText(tester), fr.shareRateLimited);
    expect(find.text(fr.shareRetry), findsOneWidget);
    expect(isActive(tester, sendKey), isTrue);
  });

  for (final bool lost in <bool>[false, true]) {
    testWidgets(
      lost
          ? 'réponse perdue puis trop de demandes : « Réessayer » envoie avec la même clé'
          : 'trop de demandes : « Réessayer » envoie avec la même clé',
      (WidgetTester tester) async {
        gateway.answer = () => lost ? const ShareUnconfirmed() : const ShareRateLimited();
        await pumpShareTracking(tester, gateway: gateway);
        await openNumber(tester);
        await tapKey(tester, sendKey);
        if (lost) {
          expect(statusText(tester), fr.shareDoubt);
          expect(isActive(tester, sendKey), isTrue);
          gateway.answer = () => const ShareRateLimited();
          await tapKey(tester, sendKey);
        }
        expect(statusText(tester), lost ? fr.shareDoubtRateLimited : fr.shareRateLimited);
        expect(find.text(fr.shareRetry), findsOneWidget);
        expect(isActive(tester, sendKey), isTrue);
        gateway.answer = () => const ShareCreated(smsSent: true, url: linkUrl);
        await tapKey(tester, sendKey);
        expect(find.text(fr.shareSentTitle), findsOneWidget);
        expect(gateway.sent, hasLength(lost ? 3 : 2));
        expect(gateway.sent.map(((String, String, String) s) => s.$2).toSet(), <String>{sentPhone});
        expect(gateway.sent.map(((String, String, String) s) => s.$3).toSet(), hasLength(1));
      },
    );
  }

  testWidgets('numéro refusé par le cœur : message sous le champ', (WidgetTester tester) async {
    gateway.answer = () => const ShareInvalidPhone();
    await pumpShareTracking(tester, gateway: gateway);
    await openNumber(tester);
    await tapKey(tester, sendKey);
    expect(find.text(fr.shareNumberInvalid), findsOneWidget);
    expect(isActive(tester, sendKey), isFalse);
  });

  testWidgets('smsSent faux : « Le SMS n\'est pas parti »', (WidgetTester tester) async {
    gateway.answer = () => const ShareCreated(smsSent: false, url: linkUrl);
    await pumpShareTracking(tester, gateway: gateway);
    await openNumber(tester);
    await tapKey(tester, sendKey);
    expect(find.text(fr.shareNotSentTitle), findsOneWidget);
  });

  testWidgets('409 : « Partage impossible », « Voir ma course » relit la course', (
    WidgetTester tester,
  ) async {
    gateway.answer = () => const ShareRideNotActive();
    final TrackingBackend backend = TrackingBackend()
      ..rideScript.addAll(<Object>[
        trackedRideJson(status: 'EN_COURSE', revision: 3, driver: driverJson()),
        trackedRideJson(status: 'TERMINEE', revision: 4),
      ]);
    await pumpShareTracking(tester, gateway: gateway, backend: backend);
    await openNumber(tester);
    await tapKey(tester, sendKey);
    expect(find.text(fr.shareInactiveText), findsOneWidget);
    await tapKey(tester, const ValueKey<String>('share-see-ride'));
    expect(find.text(fr.trackingCompletedTitle), findsOneWidget);
  });

  testWidgets('« Retour » : du numéro au choix, puis au suivi', (WidgetTester tester) async {
    await pumpShareTracking(tester, gateway: gateway);
    await openNumber(tester);
    await tapKey(tester, backKey);
    expect(find.byKey(bySmsKey), findsOneWidget);
    await tapKey(tester, backKey);
    expect(find.byKey(shareDoorKey), findsOneWidget);
  });

  testWidgets('texte à 200 % : l\'écran du numéro s\'ouvre en haut, titre et champ visibles', (
    WidgetTester tester,
  ) async {
    await pumpShareTracking(tester, gateway: gateway, textScale: 2);
    await tapKey(tester, shareDoorKey);
    double scrolled() => tester
        .state<ScrollableState>(
          find
              .descendant(
                of: find.byKey(const ValueKey<String>('share-scroll')),
                matching: find.byType(Scrollable),
              )
              .first,
        )
        .position
        .pixels;
    // Comme le passager : descendre jusqu'au bouton, puis le toucher.
    await tester.ensureVisible(find.byKey(bySmsKey));
    await tester.pump();
    expect(scrolled(), greaterThan(0));
    await tester.tap(find.byKey(bySmsKey));
    await pumpFrames(tester);
    expect(scrolled(), 0);
    final Rect screen = tester.getRect(find.byType(Scaffold).last);
    for (final Finder finder in <Finder>[find.text(fr.shareSmsTitle), find.byKey(phoneKey)]) {
      expect(finder.hitTestable(), findsOneWidget);
      final Rect rect = tester.getRect(finder);
      expect(rect.top, greaterThanOrEqualTo(screen.top));
      expect(rect.bottom, lessThanOrEqualTo(screen.bottom));
    }
  });

  testWidgets('texte à 200 % : tout défile, indicatif au-dessus, aucune erreur', (
    WidgetTester tester,
  ) async {
    await pumpShareTracking(tester, gateway: gateway, textScale: 2);
    final Rect share = tester.getRect(find.byKey(shareDoorKey));
    expect(share.width, greaterThan(300));
    await openNumber(tester);
    expect(find.text(fr.sharePhonePrefix), findsOneWidget);
    expect(
      tester.getRect(find.text(fr.sharePhonePrefix)).bottom,
      lessThanOrEqualTo(tester.getRect(find.byKey(phoneKey)).top),
    );
    await tapKey(tester, sendKey);
    expect(find.text(fr.shareSentTitle), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
