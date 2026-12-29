import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:passager/features/alert/alert_controller.dart';
import 'package:passager/features/alert/alert_gateway.dart';
import 'package:passager/features/alert/alert_models.dart';
import 'package:passager/features/alert/alert_queue.dart';
import 'package:passager/features/alert/alert_sent_screen.dart';
import 'package:passager/features/ride/order/order_controller.dart' show rideApiProvider;
import 'package:passager/features/ride/order/ride_api.dart';
import 'package:passager/home/home_screen.dart';
import 'package:passager/l10n/generated/app_localizations.dart';

import '../../support/capture_fonts.dart';
import '../rating/rate_fakes.dart' show FakeRateGateway, pumpRate;
import '../ride/order/support.dart'
    show FakeSession, OrderBackend, pumpFrames, signedInSession;
import '../ride/tracking/support.dart';
import 'alert_fakes.dart';

/// Alerte gardée sans réseau, vue de l'écran de suivi (L1-SAF-01, partie passager 2).
void main() {
  final AppLocalizations fr = frTexts();
  late FakeAlertGateway gateway;
  late FakeAlertQueue queue;

  // Vraie police Outfit : les mesures « atteignable au bas » portent sur la vraie mise en page.
  setUpAll(loadCaptureFonts);

  setUp(() {
    gateway = FakeAlertGateway();
    queue = FakeAlertQueue();
  });

  const ValueKey<String> dialogKey = ValueKey<String>('alert-dialog');
  const ValueKey<String> noticeKey = ValueKey<String>('alert-notice');
  const ValueKey<String> seenKey = ValueKey<String>('alert-notice-seen');
  const ValueKey<String> sendKey = ValueKey<String>('alert-send');

  Finder dialogText(String text) =>
      find.descendant(of: find.byKey(dialogKey), matching: find.text(text));
  Finder noticeText(String text) =>
      find.descendant(of: find.byKey(noticeKey), matching: find.text(text));

  TrackingBackend active() => TrackingBackend()
    ..rideScript.add(trackedRideJson(status: 'EN_COURSE', driver: driverJson(), vehicle: vehicleJson()));

  /// Le téléphone n'a pas de réseau : confirmation, puis geste confirmé.
  Future<ProviderContainer> queueOffline(WidgetTester tester, {double textScale = 1}) async {
    final ProviderContainer container = await pumpAlertTracking(
      tester,
      gateway: gateway,
      queue: queue,
      network: FakeNetworkStatus()..online = false,
      textScale: textScale,
    );
    await openAlert(tester);
    await tapInDialog(tester, 'alert-send');
    return container;
  }

  Future<void> alertLeavesQueue(WidgetTester tester, AlertResult result) async {
    queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
    queue.emit(FakeAlertQueue.keyOf(rideId), result);
    queue.setPending(<PendingAlert>[]);
    await pumpFrames(tester);
  }

  group('confirmation avec la file locale', () {
    testWidgets('sans réseau : le bouton reste actif et la raison dit que l\'alerte sera gardée', (
      WidgetTester tester,
    ) async {
      await pumpAlertTracking(
        tester,
        gateway: gateway,
        queue: queue,
        network: FakeNetworkStatus()..online = false,
      );

      await openAlert(tester);

      expect(find.text(fr.alertOfflineQueuedReason), findsOneWidget);
      expect(find.text(fr.alertOfflineReason), findsNothing);
      expect(tester.widget<FidjuButton>(find.byKey(sendKey)).onPressed, isNotNull);
      expect(find.byKey(const ValueKey<String>('alert-send-reason')), findsNothing);
      expect(dialogText(fr.alertConfirmText), findsOneWidget, reason: 'texte validé, inchangé');
      expect(queue.sent, isEmpty, reason: 'rien ne part avant le geste');
    });

    testWidgets('avec réseau : la confirmation est celle d\'avant, sans raison', (
      WidgetTester tester,
    ) async {
      await pumpAlertTracking(tester, gateway: gateway, queue: queue);

      await openAlert(tester);

      expect(find.text(fr.alertOfflineQueuedReason), findsNothing);
      expect(dialogText(fr.alertConfirmTitle), findsOneWidget);
      expect(dialogText(fr.alertConfirmText), findsOneWidget);
    });

    testWidgets('sans réseau : l\'alerte est gardée, l\'écran dit « en attente d\'envoi », jamais « envoyée »', (
      WidgetTester tester,
    ) async {
      await queueOffline(tester);

      expect(queue.sent, <String>[rideId]);
      expect(gateway.sent, isEmpty, reason: 'pas d\'envoi direct à côté de la file');
      expect(dialogText(fr.alertQueuedTitle), findsOneWidget);
      expect(dialogText(fr.alertQueuedTextOffline), findsOneWidget);
      expect(find.byType(AlertSentScreen), findsNothing);
      expect(find.text(fr.alertSentTitle), findsNothing);
      expect(find.byKey(sendKey), findsNothing, reason: 'aucun renvoi manuel d\'une alerte gardée');
      expect(find.text(fr.alertBackToTracking), findsOneWidget);
      expect(find.textContaining('rappel'), findsNothing);
      expect(find.textContaining('Appeler'), findsNothing);
    });

    testWidgets('avec réseau, alerte retenue par la file : le texte ne promet aucune durée', (
      WidgetTester tester,
    ) async {
      await pumpAlertTracking(tester, gateway: gateway, queue: queue);
      await openAlert(tester);

      await tapInDialog(tester, 'alert-send');

      expect(dialogText(fr.alertQueuedTitle), findsOneWidget);
      expect(dialogText(fr.alertQueuedTextOnline), findsOneWidget);
    });

    testWidgets('201 au premier essai : « Alerte envoyée », rien à relire sur le suivi', (
      WidgetTester tester,
    ) async {
      queue.answer = () => const AlertSent();
      await pumpAlertTracking(tester, gateway: gateway, queue: queue);
      await openAlert(tester);

      await tapInDialog(tester, 'alert-send');

      expect(find.byType(AlertSentScreen), findsOneWidget);
      await tester.tap(find.byKey(const ValueKey<String>('alert-back-to-tracking')));
      await pumpFrames(tester);
      expect(find.byKey(noticeKey), findsNothing);
      expect(find.byKey(alertButtonKey), findsOneWidget);
    });

    testWidgets('refus au premier essai (409) : « non envoyée », course relue, lisible au suivi', (
      WidgetTester tester,
    ) async {
      queue.answer = () => const AlertRefused(AlertFailure.notActive);
      final TrackingBackend backend = active();
      await pumpAlertTracking(tester, gateway: gateway, queue: queue, backend: backend);
      await openAlert(tester);
      final int reads = backend.rideCalls.length;

      await tapInDialog(tester, 'alert-send');

      expect(dialogText(fr.alertFailedTitle), findsOneWidget);
      expect(dialogText(fr.alertFailureNotActive), findsOneWidget);
      expect(backend.rideCalls.length, greaterThan(reads), reason: 'la course est relue');
      await tapInDialog(tester, 'alert-cancel');
      expect(noticeText(fr.alertFailedTitle), findsOneWidget);
      expect(noticeText(fr.alertFailureNotActive), findsOneWidget);
    });
  });

  group('état sur l\'écran de suivi', () {
    testWidgets('« Retour au suivi » : le bandeau dit que l\'alerte est en attente d\'envoi', (
      WidgetTester tester,
    ) async {
      await queueOffline(tester);

      await tapInDialog(tester, 'alert-cancel');

      expect(find.byKey(dialogKey), findsNothing);
      expect(noticeText(fr.alertQueuedTitle), findsOneWidget);
      expect(noticeText(fr.alertStripQueuedText), findsOneWidget);
      expect(find.byKey(seenKey), findsNothing, reason: 'une alerte gardée se retire seule');
      expect(find.text(fr.alertSentTitle), findsNothing);
      expect(find.byKey(alertButtonKey), findsOneWidget);
    });

    testWidgets('refaire le geste retrouve l\'alerte gardée, sans en créer une autre', (
      WidgetTester tester,
    ) async {
      await queueOffline(tester);
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await tapInDialog(tester, 'alert-cancel');

      await openAlert(tester);

      expect(dialogText(fr.alertQueuedTitle), findsOneWidget);
      expect(find.byKey(sendKey), findsNothing);
      expect(queue.sent, hasLength(1));
      expect(queue.retries, greaterThan(0));
    });

    testWidgets('le retour du réseau : la file envoie, le bandeau dit « Alerte envoyée » sur le 201', (
      WidgetTester tester,
    ) async {
      await queueOffline(tester);
      await tapInDialog(tester, 'alert-cancel');

      await alertLeavesQueue(tester, const AlertSent());

      expect(noticeText(fr.alertSentTitle), findsOneWidget);
      expect(noticeText(fr.alertSentText), findsOneWidget);
      expect(noticeText(fr.alertQueuedTitle), findsNothing);
      await tester.ensureVisible(find.byKey(seenKey));
      await tester.tap(find.byKey(seenKey));
      await pumpFrames(tester);
      expect(find.byKey(noticeKey), findsNothing);
    });

    testWidgets('envoyée pendant que la fenêtre est ouverte : l\'écran « Alerte envoyée » s\'ouvre', (
      WidgetTester tester,
    ) async {
      await queueOffline(tester);

      await alertLeavesQueue(tester, const AlertSent());

      expect(find.byType(AlertSentScreen), findsOneWidget);
      expect(find.byKey(dialogKey), findsNothing);
    });

    testWidgets('refus définitif au renvoi : « non envoyée » au suivi, la course est relue', (
      WidgetTester tester,
    ) async {
      final TrackingBackend backend = active();
      await pumpAlertTracking(
        tester,
        gateway: gateway,
        queue: queue,
        backend: backend,
        network: FakeNetworkStatus()..online = false,
      );
      await openAlert(tester);
      await tapInDialog(tester, 'alert-send');
      await tapInDialog(tester, 'alert-cancel');
      final int reads = backend.rideCalls.length;

      await alertLeavesQueue(tester, const AlertRefused(AlertFailure.notActive));

      expect(noticeText(fr.alertFailedTitle), findsOneWidget);
      expect(noticeText(fr.alertFailureNotActive), findsOneWidget);
      expect(find.byKey(seenKey), findsOneWidget);
      expect(find.text(fr.alertSentTitle), findsNothing);
      expect(backend.rideCalls.length, greaterThan(reads));
    });

    testWidgets('alerte restée dans la file après un redémarrage : lisible dès l\'ouverture du suivi', (
      WidgetTester tester,
    ) async {
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await pumpAlertTracking(tester, gateway: gateway, queue: queue);

      expect(noticeText(fr.alertQueuedTitle), findsOneWidget);
      expect(queue.sent, isEmpty);

      // « Alerte » ouvre l'alerte gardée, pas une confirmation : aucune seconde alerte.
      await openAlert(tester);
      expect(dialogText(fr.alertQueuedTitle), findsOneWidget);
      expect(queue.sent, isEmpty);
    });

    testWidgets('l\'alerte gardée d\'une autre course ne s\'affiche pas ici', (
      WidgetTester tester,
    ) async {
      queue.setPending(<PendingAlert>[pendingAlert('autre-course')]);

      await pumpAlertTracking(tester, gateway: gateway, queue: queue);

      expect(find.byKey(noticeKey), findsNothing);
    });

    testWidgets('au-delà de l\'âge maximal : « non envoyée », jamais « en attente »', (
      WidgetTester tester,
    ) async {
      queue.expiredBefore = DateTime.utc(2026, 12, 19);
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);

      await pumpAlertTracking(tester, gateway: gateway, queue: queue);

      expect(noticeText(fr.alertFailedTitle), findsOneWidget);
      expect(noticeText(fr.alertFailureExpired), findsOneWidget);
      expect(find.text(fr.alertQueuedTitle), findsNothing);
      expect(find.byKey(seenKey), findsOneWidget);
    });

    testWidgets('envoi non confirmé, bouton « Alerte » offert : le bandeau invite à le toucher', (
      WidgetTester tester,
    ) async {
      await queueOffline(tester);
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await tapInDialog(tester, 'alert-cancel');

      queue.setPending(<PendingAlert>[]);
      await pumpFrames(tester);

      expect(noticeText(fr.alertUncertainTitle), findsOneWidget);
      expect(noticeText(fr.alertStripUnconfirmed), findsOneWidget);
      // Refaire le geste crée une nouvelle alerte.
      await openAlert(tester);
      expect(dialogText(fr.alertConfirmTitle), findsOneWidget);
      await tapInDialog(tester, 'alert-send');
      expect(queue.sent, hasLength(2));
    });

    testWidgets('envoi non confirmé, course terminée : le bandeau ne parle pas du bouton', (
      WidgetTester tester,
    ) async {
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await pumpAlertTracking(tester, gateway: gateway, queue: queue, status: 'TERMINEE');
      expect(noticeText(fr.alertQueuedTitle), findsOneWidget);

      queue.setPending(<PendingAlert>[]);
      await pumpFrames(tester);

      expect(noticeText(fr.alertUncertainTitle), findsOneWidget);
      expect(noticeText(fr.alertStripUnconfirmedNoButton), findsOneWidget);
      expect(find.byKey(alertButtonKey), findsNothing);
    });
  });

  group('après la course', () {
    testWidgets('« Course payée » : une alerte gardée puis refusée se lit sur l\'écran de la note', (
      WidgetTester tester,
    ) async {
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await pumpRate(tester, gateway: FakeRateGateway(), overrides: <Override>[
        alertQueueProvider.overrideWithValue(queue),
      ]);

      expect(noticeText(fr.alertQueuedTitle), findsOneWidget);

      queue.emit(FakeAlertQueue.keyOf(rideId), const AlertRefused(AlertFailure.notActive));
      queue.setPending(<PendingAlert>[]);
      await pumpFrames(tester);

      expect(noticeText(fr.alertFailedTitle), findsOneWidget);
      expect(noticeText(fr.alertFailureNotActive), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    /// Accueil seul : l'app rouverte après la fin de la course n'ouvre plus le suivi.
    Future<void> pumpHome(WidgetTester tester, {double textScale = 1}) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(360, 800);
      addTearDown(tester.view.reset);
      await tester.pumpWidget(
        ProviderScope(
          overrides: <Override>[
            sessionControllerProvider.overrideWith(() => FakeSession(signedInSession())),
            alertQueueProvider.overrideWithValue(queue),
            rideApiProvider.overrideWithValue(RideApi(OrderBackend().client)),
            networkStatusProvider.overrideWithValue(FakeNetworkStatus()),
          ],
          child: MaterialApp(
            theme: FidjuTheme.light(),
            locale: const Locale('fr'),
            supportedLocales: AppLocalizations.supportedLocales,
            localizationsDelegates: AppLocalizations.localizationsDelegates,
            builder: (BuildContext context, Widget? child) => MediaQuery(
              data: MediaQuery.of(context).copyWith(textScaler: TextScaler.linear(textScale)),
              child: child!,
            ),
            home: const HomeScreen(),
          ),
        ),
      );
      await pumpFrames(tester);
    }

    testWidgets('accueil : alerte gardée « en attente », puis son refus, jusqu\'à « Compris »', (
      WidgetTester tester,
    ) async {
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await pumpHome(tester);

      expect(noticeText(fr.alertQueuedTitle), findsOneWidget);

      queue.emit(FakeAlertQueue.keyOf(rideId), const AlertRefused(AlertFailure.notActive));
      queue.setPending(<PendingAlert>[]);
      await pumpFrames(tester);

      expect(noticeText(fr.alertFailureNotActive), findsOneWidget);
      await tester.tap(find.byKey(seenKey));
      await pumpFrames(tester);
      expect(find.byKey(noticeKey), findsNothing);
    });

    testWidgets('accueil sans alerte : rien n\'est ajouté ; à 200 % le bandeau ne déborde pas', (
      WidgetTester tester,
    ) async {
      await pumpHome(tester, textScale: 2);
      expect(find.byKey(noticeKey), findsNothing);

      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await pumpFrames(tester);

      expect(find.byKey(noticeKey), findsOneWidget);
      expect(tester.takeException(), isNull);
    });
  });

  group('session perdue avec une alerte en attente', () {
    Future<void> lose(WidgetTester tester, ProviderContainer container, SessionEndReason reason) async {
      await (container.read(sessionControllerProvider.notifier) as FakeSession).endBecause(reason);
      await pumpFrames(tester);
    }

    testWidgets('compte désactivé, fenêtre ouverte : elle dit que l\'alerte n\'est pas partie, puis le suivi', (
      WidgetTester tester,
    ) async {
      final ProviderContainer container = await queueOffline(tester);

      await lose(tester, container, SessionEndReason.accountDisabled);

      expect(dialogText(fr.alertFailedTitle), findsOneWidget);
      expect(dialogText(fr.alertFailureAccountDisabled), findsOneWidget);
      expect(find.byKey(sendKey), findsNothing);
      await tapInDialog(tester, 'alert-cancel');
      expect(noticeText(fr.alertFailureAccountDisabled), findsOneWidget);
      expect(tester.takeException(), isNull);
    });

    testWidgets('compte désactivé, fenêtre fermée : le bandeau le dit sur le suivi', (
      WidgetTester tester,
    ) async {
      final ProviderContainer container = await queueOffline(tester);
      await tapInDialog(tester, 'alert-cancel');

      await lose(tester, container, SessionEndReason.accountDisabled);

      expect(noticeText(fr.alertFailedTitle), findsOneWidget);
      expect(noticeText(fr.alertFailureAccountDisabled), findsOneWidget);
    });

    testWidgets('session expirée, fenêtre ouverte : elle se ferme, le bandeau dit d\'attendre la reconnexion', (
      WidgetTester tester,
    ) async {
      final ProviderContainer container = await queueOffline(tester);

      await lose(tester, container, SessionEndReason.refreshRejected);

      expect(find.byKey(dialogKey), findsNothing);
      expect(noticeText(fr.alertQueuedTitle), findsOneWidget);
      expect(noticeText(fr.alertStripAwaitingLoginText), findsOneWidget);
      expect(find.text(fr.alertSentTitle), findsNothing);
      expect(tester.takeException(), isNull);
    });
  });

  group('fin de session et changement de compte', () {
    testWidgets('la session se ferme, fenêtre ouverte : elle se ferme sans rien promettre', (
      WidgetTester tester,
    ) async {
      final ProviderContainer container = await queueOffline(tester);
      expect(dialogText(fr.alertQueuedTitle), findsOneWidget);

      (container.read(sessionControllerProvider.notifier) as FakeSession).closeSession();
      await pumpFrames(tester);

      expect(find.byKey(dialogKey), findsNothing);
      expect(find.byKey(noticeKey), findsNothing);
      expect(container.read(alertControllerProvider).rideId, isNull);
    });

    testWidgets('un autre compte se connecte : le bandeau de l\'alerte du premier disparaît', (
      WidgetTester tester,
    ) async {
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      final ProviderContainer container = await pumpAlertTracking(
        tester,
        gateway: gateway,
        queue: queue,
      );
      expect(find.byKey(noticeKey), findsOneWidget);

      queue.setPending(<PendingAlert>[]);
      (container.read(sessionControllerProvider.notifier) as FakeSession).openSession(
        userId: 'u-2',
      );
      await pumpFrames(tester);

      expect(find.byKey(noticeKey), findsNothing);
      expect(container.read(alertControllerProvider).showsNotice, isFalse);
    });
  });

  group('sans file locale', () {
    testWidgets('la base ne s\'est pas ouverte : envoi direct, inactif sans réseau, texte d\'avant', (
      WidgetTester tester,
    ) async {
      await pumpAlertTracking(
        tester,
        gateway: gateway,
        network: FakeNetworkStatus()..online = false,
      );

      await openAlert(tester);

      expect(find.text(fr.alertOfflineReason), findsOneWidget);
      expect(find.text(fr.alertOfflineQueuedReason), findsNothing);
      expect(
        tester
            .widget<TextButton>(
              find.descendant(of: find.byKey(sendKey), matching: find.byType(TextButton)),
            )
            .onPressed,
        isNull,
      );
      expect(find.byKey(noticeKey), findsNothing);
    });
  });

  group('texte à 200 %', () {
    testWidgets('fenêtre « en attente d\'envoi » : « Retour au suivi » atteignable au bas', (
      WidgetTester tester,
    ) async {
      await queueOffline(tester, textScale: 2);

      await scrollAlertDialogToBottom(tester);

      expect(dialogText(fr.alertQueuedTitle), findsOneWidget);
      expect(fitsInFrame(tester, find.byKey(const ValueKey<String>('alert-cancel'))), isTrue);
      expect(tester.takeException(), isNull);
    });

    testWidgets('confirmation sans réseau : bouton et raison atteignables au bas', (
      WidgetTester tester,
    ) async {
      await pumpAlertTracking(
        tester,
        gateway: gateway,
        queue: queue,
        network: FakeNetworkStatus()..online = false,
        textScale: 2,
      );
      await openAlert(tester);

      await scrollAlertDialogToBottom(tester);

      expect(fitsInFrame(tester, find.byKey(sendKey)), isTrue);
      expect(fitsInFrame(tester, find.byKey(const ValueKey<String>('alert-cancel'))), isTrue);
      expect(tester.takeException(), isNull);
    });

    testWidgets('bandeau du suivi : texte entier, « Compris » de 48 dp au moins', (
      WidgetTester tester,
    ) async {
      queue.expiredBefore = DateTime.utc(2026, 12, 19);
      queue.setPending(<PendingAlert>[pendingAlert(rideId)]);
      await pumpAlertTracking(tester, gateway: gateway, queue: queue, textScale: 2);

      final Rect notice = tester.getRect(find.byKey(noticeKey));
      expect(notice.left, greaterThanOrEqualTo(0));
      expect(notice.right, lessThanOrEqualTo(360));
      final Size seen = tester.getSize(find.byKey(seenKey));
      expect(seen.height, greaterThanOrEqualTo(48));
      expect(seen.width, greaterThanOrEqualTo(48));
      expect(tester.takeException(), isNull);
    });
  });
}
